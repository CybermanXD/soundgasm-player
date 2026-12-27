package com.myaudio.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Keeps the app alive so audio continues with the screen off.
 * B1 fix: wake lock is released on stop (not held for 6h blindly).
 * B2 fix: accepts ACTION_STOP intent from JS bridge to tear down on pause.
 */
public class PlayService extends Service {
    static final String ACTION_STOP = "com.myaudio.app.STOP";
    private PowerManager.WakeLock lock;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        /* B1+B2: stop intent tears down service + wake lock immediately */
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            releaseWakeLock();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "play")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Soundgasm Player")
                .setContentText("Tap to open the player")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        startForeground(1, n);
        if (lock == null) {
            lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "myaudio:play");
            lock.acquire(6 * 60 * 60 * 1000L);
        }
        return START_NOT_STICKY;
    }

    private void releaseWakeLock() {
        if (lock != null && lock.isHeld()) lock.release();
        lock = null;
    }

    @Override public void onDestroy() {
        releaseWakeLock();
        super.onDestroy();
    }

    @Override public void onTaskRemoved(Intent root) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
