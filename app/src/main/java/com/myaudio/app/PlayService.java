package com.myaudio.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.webkit.WebView;

import java.lang.ref.WeakReference;

/**
 * Foreground service with media notification for background audio playback.
 * Phase 5: Rich notification with prev/play-pause/next buttons, track metadata,
 * MediaSession for lock-screen and Bluetooth controls, and JS callback for actions.
 */
public class PlayService extends Service {
    static final String ACTION_STOP = "com.myaudio.app.STOP";
    static final String ACTION_PLAY_PAUSE = "com.myaudio.app.PLAY_PAUSE";
    static final String ACTION_NEXT = "com.myaudio.app.NEXT";
    static final String ACTION_PREV = "com.myaudio.app.PREV";
    static final String ACTION_UPDATE = "com.myaudio.app.UPDATE";

    private static WeakReference<WebView> webRef;
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** Called by MainActivity to give the service a reference for JS callbacks. */
    static void setWebView(WebView w) { webRef = new WeakReference<>(w); }

    private PowerManager.WakeLock lock;
    private MediaSession session;
    private String trackTitle = "Soundgasm Player";
    private String trackArtist = "";
    private boolean isPlaying = true;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        final String action = intent.getAction();

        /* Full stop — tear down everything */
        if (ACTION_STOP.equals(action)) {
            isPlaying = false;
            syncState();
            releaseWakeLock();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        /* Notification button → evaluate JS in the WebView */
        if (ACTION_PLAY_PAUSE.equals(action)) { evalJs("toggle()"); return START_NOT_STICKY; }
        if (ACTION_NEXT.equals(action))        { evalJs("step(1)");  return START_NOT_STICKY; }
        if (ACTION_PREV.equals(action))        { evalJs("step(-1)"); return START_NOT_STICKY; }

        /* Pause update — keep service, update notification to show play icon */
        if (ACTION_UPDATE.equals(action)) {
            String t = intent.getStringExtra("title");
            String a = intent.getStringExtra("artist");
            if (t != null) trackTitle = t;
            if (a != null) trackArtist = a;
            isPlaying = intent.getBooleanExtra("playing", false);
            if (!isPlaying) releaseWakeLock();
            ensureSession();
            syncState();
            showNotification();
            return START_NOT_STICKY;
        }

        /* Normal start — playing */
        String t = intent.getStringExtra("title");
        String a = intent.getStringExtra("artist");
        if (t != null) trackTitle = t;
        if (a != null) trackArtist = a;
        isPlaying = true;

        ensureSession();
        syncState();
        showNotification();

        if (lock == null) {
            lock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "myaudio:play");
            lock.acquire(6 * 60 * 60 * 1000L);
        }
        return START_NOT_STICKY;
    }

    private void ensureSession() {
        if (session != null) return;
        session = new MediaSession(this, "SoundgasmPlayer");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay()           { evalJs("toggle()"); }
            @Override public void onPause()          { evalJs("toggle()"); }
            @Override public void onSkipToNext()     { evalJs("step(1)"); }
            @Override public void onSkipToPrevious() { evalJs("step(-1)"); }
            @Override public void onStop()           { evalJs("au.pause()"); }
        });
        session.setActive(true);
    }

    private void syncState() {
        if (session == null) return;
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(isPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP)
                .build());
    }

    private void showNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW));

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);

        Notification.Action prev = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                "Previous", pi(ACTION_PREV, 1)).build();
        Notification.Action pp = new Notification.Action.Builder(
                Icon.createWithResource(this, isPlaying
                        ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                isPlaying ? "Pause" : "Play", pi(ACTION_PLAY_PAUSE, 2)).build();
        Notification.Action next = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_next),
                "Next", pi(ACTION_NEXT, 3)).build();

        Notification.Builder b = new Notification.Builder(this, "play")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(trackTitle)
                .setContentText(trackArtist)
                .setContentIntent(open)
                .setOngoing(isPlaying)
                .addAction(prev).addAction(pp).addAction(next);

        if (session != null) {
            b.setStyle(new Notification.MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2));
        }

        startForeground(1, b.build());
    }

    private PendingIntent pi(String action, int code) {
        return PendingIntent.getService(this, code,
                new Intent(this, PlayService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
    }

    /** Evaluate JavaScript in the main WebView from service context. */
    private static void evalJs(String js) {
        WebView w = webRef != null ? webRef.get() : null;
        if (w != null) main.post(() -> w.evaluateJavascript(js, null));
    }

    private void releaseWakeLock() {
        if (lock != null && lock.isHeld()) lock.release();
        lock = null;
    }

    @Override
    public void onDestroy() {
        if (session != null) { session.setActive(false); session.release(); session = null; }
        releaseWakeLock();
        super.onDestroy();
    }

    @Override public void onTaskRemoved(Intent root) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
