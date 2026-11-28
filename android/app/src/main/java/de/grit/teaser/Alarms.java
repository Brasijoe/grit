package de.grit.teaser;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Wecker für geplante Teaser: meldet sie genau zum geplanten Zeitpunkt. */
public class Alarms extends BroadcastReceiver {
    private static PendingIntent pending(Context c, String uid, int month, String text) {
        Intent i = new Intent(c, Alarms.class).setAction("de.grit.teaser.ALARM." + uid)
                .putExtra("uid", uid).putExtra("monat", month).putExtra("text", text);
        return PendingIntent.getBroadcast(c, uid.hashCode(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void set(Context c, String uid, int month, String text, long atMs) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = pending(c, uid, month, text);
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
        } catch (RuntimeException e) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi); } catch (RuntimeException ignored) { }
        }
    }

    static void cancel(Context c, String uid) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(pending(c, uid, 0, ""));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String uid = i.getStringExtra("uid");
        if (uid != null) Teasers.fromAlarm(c, uid, i.getIntExtra("monat", 0), i.getStringExtra("text"));
    }
}
