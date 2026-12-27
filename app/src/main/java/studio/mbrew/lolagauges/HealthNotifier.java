package studio.mbrew.lolagauges;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import studio.mbrew.lolagauges.obd.Insights;
import studio.mbrew.lolagauges.obd.ObdManager;

/** Tells the user once when the Health check turns up something new to watch or fix. */
public final class HealthNotifier {

    private static final String CHANNEL = "health";

    private HealthNotifier() {
    }

    /** The current findings that are worth acting on or watching. */
    public static List<Insights.Finding> concerns(Context c) {
        ObdManager obd = ObdManager.get(c);
        List<Insights.Finding> out = new ArrayList<>();
        if (obd.isDemo()) {
            return out;
        }
        for (Insights.Finding f : Insights.analyze(obd.health(), obd.diagnostics(),
                Prefs.imperial(c))) {
            if (f.severity >= Insights.WATCH) {
                out.add(f);
            }
        }
        return out;
    }

    public static void check(Context c) {
        List<Insights.Finding> now = concerns(c);
        Set<String> before = new HashSet<>(Arrays.asList(Prefs.healthNotified(c).split(",")));
        List<String> ids = new ArrayList<>();
        Insights.Finding fresh = null;
        for (Insights.Finding f : now) {
            ids.add(f.id);
            if (fresh == null && !before.contains(f.id)) {
                fresh = f;
            }
        }
        // Remember what is current, so a finding that goes away and returns is announced again.
        Prefs.setHealthNotified(c, String.join(",", ids));
        if (fresh == null) {
            return;
        }
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Health check",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 3,
                new Intent(c, ToolsActivity.class)
                        .putExtra(ToolsActivity.EXTRA_TAB, ToolsActivity.TAB_HEALTH),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_gauge)
                .setContentTitle("Health check: " + fresh.title)
                .setContentText(fresh.evidence)
                .setStyle(new Notification.BigTextStyle().bigText(fresh.evidence))
                .setContentIntent(open)
                .setAutoCancel(true);
        try {
            nm.notify(4, b.build());
        } catch (RuntimeException ignored) {
            // notifications are switched off for the app
        }
    }
}
