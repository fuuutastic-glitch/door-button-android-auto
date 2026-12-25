package local.doorbutton;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** Waits 20 seconds, then presses the button once, but only if the phone is locked. */
public class LockedTestService extends Service {
    static final String ACTION_START = "start";
    static final String ACTION_CANCEL = "cancel";
    static final String EXTRA_DOOR = "door";
    static final int DELAY_SECONDS = 20;
    private static final String CHANNEL = "test";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private boolean pending;
    private String doorKey;

    private final Runnable fire = () -> {
        pending = false;
        WidgetHolder holder = WidgetHolder.get(this);
        if (holder.isLocked()) {
            for (WidgetHolder.Door door : holder.doors()) {
                if (door.key().equals(doorKey)) {
                    holder.press(door, "Locked test");
                }
            }
        } else {
            holder.log("Locked test: skipped, the phone was not locked");
        }
        // Stay alive briefly so the widget's own work is not cut short.
        handler.postDelayed(this::stopSelf, 10_000);
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (!ACTION_START.equals(action)) {
            if (pending) {
                WidgetHolder.get(this).log("Locked test: cancelled");
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Locked test", NotificationManager.IMPORTANCE_LOW));
        PendingIntent cancel = PendingIntent.getService(this, 0,
                new Intent(this, LockedTestService.class).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("Door Button test armed")
                .setContentText("Lock the phone now. The door may open.")
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, "Cancel", cancel).build())
                .build();
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);

        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "doorbutton:locked");
            wakeLock.acquire(60_000);
        }
        handler.removeCallbacksAndMessages(null);
        doorKey = intent.getStringExtra(EXTRA_DOOR);
        pending = true;
        handler.postDelayed(fire, DELAY_SECONDS * 1000L);
        WidgetHolder.get(this).log("Locked test: armed, lock the phone within "
                + DELAY_SECONDS + " seconds");
        return START_NOT_STICKY;
    }

    @Override
    public void onTimeout(int startId) {
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
