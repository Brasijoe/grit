package de.grit.teaser;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobScheduler;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

/** Zeigt, ob Benachrichtigungen ankommen können und was die letzten Prüfungen ergeben haben. */
public class StatusActivity extends Activity {
    private TextView info;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundColor(Color.parseColor("#F7EEF0"));
        info = new TextView(this);
        info.setTextSize(15);
        info.setTextColor(Color.parseColor("#3A2A30"));
        info.setTextIsSelectable(true);
        box.addView(info);
        box.addView(button("Jetzt prüfen und melden", () -> new Thread(() -> {
            try { Teasers.check(this, true, "Status: Jetzt prüfen"); } catch (Exception ignored) { }
            runOnUiThread(this::refresh);
        }).start()));
        box.addView(button("Testbenachrichtigung senden", () -> {
            if (!Teasers.canNotify(this)) Teasers.log(this, "Testbenachrichtigung: Benachrichtigungen aus");
            else { Teasers.show(this, 0, "status-test", "Wenn du das siehst, kommen Benachrichtigungen an ✅"); Teasers.log(this, "Testbenachrichtigung gesendet"); }
            refresh();
        }));
        box.addView(button("Benachrichtigungs-Einstellungen", () -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()))));
        box.addView(button("App-Einstellungen (Akku)", () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())))));
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#F7EEF0"));
        sv.addView(box);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Teasers.schedule(this);
        refresh();
    }

    private Button button(String label, Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private static String yn(boolean b) { return b ? "ja ✅" : "NEIN ❌"; }

    private void refresh() {
        StringBuilder s = new StringBuilder();
        s.append(getString(R.string.app_name)).append(" · Version ").append(BuildConfig.VERSION_NAME).append("\n\n");
        NotificationManager nm = getSystemService(NotificationManager.class);
        s.append("Benachrichtigungen erlaubt: ").append(yn(Teasers.canNotify(this))).append("\n");
        if (nm != null) {
            NotificationChannel ch = nm.getNotificationChannel(Teasers.CHANNEL);
            if (ch != null) s.append("Kanal „Neue Teaser“ an: ").append(yn(ch.getImportance() != NotificationManager.IMPORTANCE_NONE)).append("\n");
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null) s.append("Vom Energiesparen ausgenommen: ").append(yn(pm.isIgnoringBatteryOptimizations(getPackageName()))).append("\n");
        if (Build.VERSION.SDK_INT >= 28) {
            android.app.usage.UsageStatsManager us = getSystemService(android.app.usage.UsageStatsManager.class);
            if (us != null) {
                int b = us.getAppStandbyBucket();
                String n = b <= 10 ? "aktiv" : b <= 20 ? "oft genutzt" : b <= 30 ? "selten genutzt" : b <= 40 ? "kaum genutzt (Prüfung stark gebremst)" : "eingeschränkt (Prüfung fast nie)";
                s.append("Android-Einstufung: ").append(n).append("\n");
            }
        }
        JobScheduler js = getSystemService(JobScheduler.class);
        s.append("Hintergrundprüfung geplant: ").append(yn(js != null && js.getPendingJob(1) != null)).append("\n");
        SharedPreferences p = getSharedPreferences("teaser", MODE_PRIVATE);
        s.append("\nLetzte Prüfungen:\n");
        try {
            JSONArray a = new JSONArray(p.getString("log", "[]"));
            if (a.length() == 0) s.append("(noch keine)\n");
            for (int i = 0; i < a.length(); i++) s.append("• ").append(a.optString(i)).append("\n");
        } catch (Exception e) { s.append("(nicht lesbar)\n"); }
        s.append("\n„Hintergrund“ sollte etwa alle 15 bis 60 Minuten auftauchen. Fehlt es stundenlang, bremst das Handy die App.");
        info.setText(s);
    }
}
