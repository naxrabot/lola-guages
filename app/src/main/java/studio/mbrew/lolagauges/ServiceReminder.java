package studio.mbrew.lolagauges;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Posts at most one notification a day when a service reminder is due or coming up. */
public final class ServiceReminder {

    private static final String CHANNEL = "service";

    private ServiceReminder() {
    }

    /** One line per reminder that is due or within 500 miles / 14 days. */
    public static List<String> dueLines(Context c) {
        List<String> out = new ArrayList<>();
        String saved = Prefs.maintenance(c);
        if (saved == null) {
            return out; // the user has not opened the Service section yet
        }
        double odo = Prefs.odometerKm(c);
        long now = System.currentTimeMillis();
        boolean imperial = Prefs.imperial(c);
        for (Maintenance.Item i : Maintenance.decode(saved)) {
            if (Maintenance.isSoon(i, odo, now)) {
                out.add(i.name + ": " + Maintenance.status(i, odo, now, imperial));
            }
        }
        return out;
    }

    public static void check(Context c) {
        List<String> lines = dueLines(c);
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (lines.isEmpty() || today.equals(Prefs.lastReminderDay(c))) {
            return;
        }
        Prefs.setLastReminderDay(c, today);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Service reminders",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 1,
                new Intent(c, ToolsActivity.class)
                        .putExtra(ToolsActivity.EXTRA_TAB, ToolsActivity.TAB_SERVICE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_gauge)
                .setContentTitle(lines.size() == 1 ? "Service coming up"
                        : lines.size() + " services coming up")
                .setContentText(lines.get(0))
                .setStyle(new Notification.BigTextStyle().bigText(String.join("\n", lines)))
                .setContentIntent(open)
                .setAutoCancel(true);
        try {
            nm.notify(2, b.build());
        } catch (RuntimeException ignored) {
            // notifications are switched off for the app
        }
    }
}
