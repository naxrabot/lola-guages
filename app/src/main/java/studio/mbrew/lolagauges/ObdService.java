package studio.mbrew.lolagauges;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import studio.mbrew.lolagauges.obd.ObdManager;

/**
 * Keeps the app alive while it is connected to the adapter and the phone screen is off or
 * another app is in front. The connection itself lives in ObdManager.
 */
public final class ObdService extends Service {

    private static final String CHANNEL = "obd_link";

    private static volatile boolean running;

    /** True while the phone app is holding the connection open. */
    public static boolean isRunning() {
        return running;
    }

    public static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, ObdService.class));
        } catch (RuntimeException e) {
            // Not allowed right now (app in background). Gauges still work while visible.
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, ObdService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "OBD connection",
                NotificationManager.IMPORTANCE_LOW));
        // Reopen the existing screen instead of stacking a second copy on top of it.
        Intent launch = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, launch,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Lolla Gauges")
                .setContentText("Connected to the OBD adapter")
                .setSmallIcon(R.drawable.ic_gauge)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(1, n);
            }
        } catch (RuntimeException e) {
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    /** The app was swiped away: let go of the adapter unless the car screen is using it. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        ObdManager obd = ObdManager.get(this);
        if (!obd.hasCarClient()) {
            obd.stop();
        }
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
