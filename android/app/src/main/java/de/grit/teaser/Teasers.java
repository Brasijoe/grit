package de.grit.teaser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Holt die freigegebenen Teaser von der Website und meldet neue als Benachrichtigung. */
final class Teasers {
    static final String CHANNEL = "teaser";
    private static final int JOB_ID = 1;
    private static final int B64 = Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP;

    static String file() { return BuildConfig.TEST ? "teaser-test.json" : "teaser.json"; }

    /** Alle 15 Minuten im Hintergrund nachsehen (Android legt den genauen Zeitpunkt fest). */
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        try {
            if (js.getPendingJob(JOB_ID) != null) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, TeaserJob.class))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
        } catch (RuntimeException e) {
            // Ohne Hintergrundprüfung läuft die App trotzdem; nie deswegen abstürzen.
            android.util.Log.w("Teasers", "Job nicht geplant", e);
        }
    }

    /**
     * Lädt die Teaser. Neue (noch nicht gesehene) werden gemeldet, wenn notify true ist.
     * notify false = App ist offen: Teaser gilt als gesehen, ohne Meldung.
     * Ein Teaser zählt als neu, wenn er neu freigegeben wurde (uid + Freigabezeitpunkt),
     * also auch nach Zurückziehen und erneutem Freigeben. Solange Benachrichtigungen
     * nicht erlaubt sind, bleibt er offen und wird gemeldet, sobald sie erlaubt sind.
     */
    static synchronized void check(Context c, boolean notify) throws Exception {
        if (BuildConfig.APP_KEY.isEmpty()) return;
        URL url = new URL(BuildConfig.SITE + file() + "?t=" + System.currentTimeMillis());
        HttpURLConnection con = (HttpURLConnection) url.openConnection();
        con.setUseCaches(false);
        con.setConnectTimeout(15000);
        con.setReadTimeout(15000);
        int code = con.getResponseCode();
        if (code == 404) return;
        if (code != 200) throw new IOException("HTTP " + code);
        String body;
        try (InputStream in = con.getInputStream()) { body = new String(readAll(in), StandardCharsets.UTF_8); }

        JSONObject all = new JSONObject(body);
        SharedPreferences p = c.getSharedPreferences("teaser", Context.MODE_PRIVATE);
        boolean canNotify = canNotify(c);
        Set<String> seen = new HashSet<>(p.getStringSet("seen", new HashSet<>()));
        Set<String> now = new HashSet<>(), planned = new HashSet<>();
        Iterator<String> it = all.keys();
        while (it.hasNext()) {
            String id = it.next();
            JSONArray arr = all.optJSONArray(id);
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t;
                try { t = decrypt(arr.getString(i)); } catch (Exception e) { continue; }
                String uid = t.optString("uid", arr.getString(i));
                String rel = t.optString("rel", "");
                String key = rel.isEmpty() ? uid : uid + ":" + rel;
                String text = t.optString("text", "");
                int month = Integer.parseInt(id);
                long atMs = 0;
                try { String at = t.optString("at", ""); if (!at.isEmpty()) atMs = java.time.Instant.parse(at).toEpochMilli(); }
                catch (Exception ignored) { /* unlesbarer Zeitpunkt: sofort zeigen */ }
                if (atMs > System.currentTimeMillis()) {
                    // Geplant: Wecker stellen, damit die Meldung pünktlich kommt (auch ohne Netz).
                    Alarms.set(c, key, month, text, atMs);
                    planned.add(key);
                    continue;
                }
                if (seen.contains(key) || !notify) { now.add(key); continue; }
                if (!canNotify) continue; // offen lassen, bis Benachrichtigungen erlaubt sind
                show(c, month, uid, text);
                now.add(key);
            }
        }
        // Wecker für zurückgezogene geplante Teaser wieder entfernen
        for (String old : p.getStringSet("planned", new HashSet<>())) if (!planned.contains(old)) Alarms.cancel(c, old);
        // Was der Wecker schon gemeldet hat, bleibt gesehen
        for (String s : seen) if (!now.contains(s) && p.getStringSet("alarmed", new HashSet<>()).contains(s)) now.add(s);
        p.edit().putStringSet("seen", now).putStringSet("planned", planned).apply();
    }

    /** Vom Wecker aufgerufen: einmalig melden und als gesehen merken. */
    static synchronized void fromAlarm(Context c, String uid, int month, String text) {
        SharedPreferences p = c.getSharedPreferences("teaser", Context.MODE_PRIVATE);
        Set<String> seen = new HashSet<>(p.getStringSet("seen", new HashSet<>()));
        if (seen.contains(uid)) return;
        if (!canNotify(c)) return; // die nächste Prüfung meldet ihn, sobald es erlaubt ist
        seen.add(uid);
        Set<String> alarmed = new HashSet<>(p.getStringSet("alarmed", new HashSet<>()));
        alarmed.add(uid);
        p.edit().putStringSet("seen", seen).putStringSet("alarmed", alarmed).apply();
        show(c, month, uid, text);
    }

    static boolean canNotify(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        if (android.os.Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    static JSONObject decrypt(String s) throws Exception {
        byte[] raw = Base64.decode(s, B64);
        byte[] key = Base64.decode(BuildConfig.APP_KEY, B64);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, raw, 0, 12));
        byte[] plain = ci.doFinal(raw, 12, raw.length - 12);
        return new JSONObject(new String(plain, StandardCharsets.UTF_8));
    }

    static final String[] DATES = {"18. Dezember", "30. Januar", "20. Februar", "26. März", "14. April", "7. Mai"};

    static void show(Context c, int month, String uid, String text) {
        if (text == null || text.isEmpty()) text = "Schau gleich in die App 👀";
        String date = month >= 1 && month <= DATES.length ? " · " + DATES[month - 1] : "";
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Neue Teaser", NotificationManager.IMPORTANCE_HIGH));
        Intent open = new Intent(c, MainActivity.class)
                .putExtra("monat", month)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, uid.hashCode(), open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle((BuildConfig.TEST ? "Test · " : "") + "🎁 Neuer Teaser · Monat " + month + date)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try { nm.notify(uid.split(":")[0].hashCode(), n); } catch (SecurityException ignored) { /* Benachrichtigungen nicht erlaubt */ }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private Teasers() {}
}
