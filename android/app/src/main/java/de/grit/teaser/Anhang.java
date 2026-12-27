package de.grit.teaser;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Von der Website aufgerufen (window.GritApp.openFile): lädt einen verschlüsselten Anhang, entschlüsselt ihn und öffnet ihn. */
public final class Anhang {
    private final Activity a;
    private volatile boolean busy = false;

    public Anhang(Activity a) { this.a = a; }

    @JavascriptInterface
    public boolean ready() { return true; }

    @JavascriptInterface
    public void openFile(String fid, String name, String mime) {
        Teasers.log(a, "Anhang öffnen: " + name);
        if (fid == null || !fid.matches("[A-Za-z0-9_-]{6,40}")) { Teasers.log(a, "Anhang: ungültige Kennung"); return; }
        if (busy) return;
        busy = true;
        a.runOnUiThread(() -> Toast.makeText(a, "Wird geöffnet …", Toast.LENGTH_SHORT).show());
        new Thread(() -> {
            try {
                File f = fetch(fid, safeName(name));
                open(f, mimeOf(f.getName(), mime));
            } catch (Exception e) {
                Teasers.log(a, "Anhang Fehler: " + e.getClass().getSimpleName() + " " + e.getMessage());
                a.runOnUiThread(() -> Toast.makeText(a, "Die Datei konnte nicht geladen werden.", Toast.LENGTH_LONG).show());
            } finally { busy = false; }
        }).start();
    }

    static String safeName(String n) {
        if (n == null) n = "";
        n = n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (n.isEmpty() || n.startsWith(".")) n = "Datei" + n;
        return n.length() > 100 ? n.substring(n.length() - 100) : n;
    }

    private static String mimeOf(String name, String mime) {
        if (mime != null && mime.matches("[a-z]+/[A-Za-z0-9.+-]+") && !mime.equals("application/octet-stream")) return mime;
        int dot = name.lastIndexOf('.');
        String m = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase());
        return m != null ? m : "application/octet-stream";
    }

    private File fetch(String fid, String name) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(BuildConfig.SITE + "dateien/" + fid + ".bin?t=" + System.currentTimeMillis()).openConnection();
        con.setUseCaches(false);
        con.setConnectTimeout(15000);
        con.setReadTimeout(60000);
        if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = con.getInputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        byte[] raw = out.toByteArray();
        byte[] key = android.util.Base64.decode(BuildConfig.APP_KEY, android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, raw, 0, 12));
        byte[] plain = ci.doFinal(raw, 12, raw.length - 12);
        File dir = new File(a.getCacheDir(), DateiProvider.DIR + "/" + fid);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("kein Speicher");
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(plain); }
        return f;
    }

    private void open(File f, String mime) {
        Uri uri = DateiProvider.uriFor(a, f);
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent send = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.runOnUiThread(() -> {
            try { a.startActivity(Intent.createChooser(view, "Öffnen mit")); }
            catch (Exception e) {
                Teasers.log(a, "Anhang: keine App zum Öffnen (" + mime + ")");
                try { a.startActivity(Intent.createChooser(send, "Speichern oder teilen")); }
                catch (Exception e2) { Toast.makeText(a, "Keine App zum Öffnen gefunden.", Toast.LENGTH_LONG).show(); }
            }
        });
    }
}
