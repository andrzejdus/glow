package pl.gogoad.glow;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * The foreground service behind background recording. It runs for as long as background recording
 * is on and Glow is off screen, and Android shows its notification all that time: while it records,
 * and while it waits for the device.
 */
public class RecorderService extends Service {

    private static final String CHANNEL = "background";
    private static final int NOTIFICATION = 1;
    /** After the recorder gave up (Bluetooth off, say), a new one tries this much later. */
    private static final long RETRY_MS = 60_000;

    /** The running service, so the app's calls reach it without another start. */
    static volatile RecorderService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Recorder recorder;
    private String shown = "";
    private boolean stopping;

    void post(Runnable r) {
        main.post(r);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        thread = new HandlerThread("glow-recorder");
        thread.start();
        ContextCompat.registerReceiver(this, bluetooth, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /**
     * Bluetooth came back on: a recorder that gave up because it was off starts again now, not at the
     * next retry, which OnePlus holds back for as long as it keeps the process frozen (up to a quarter
     * of an hour, seen). The broadcast wakes the process.
     */
    private final BroadcastReceiver bluetooth = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) != BluetoothAdapter.STATE_ON) return;
            if (recorder != null || instance != RecorderService.this || stopping) return;
            Background.note(RecorderService.this, "Bluetooth on");
            main.removeCallbacks(retry);
            sync();
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Started again while stopping: Android keeps this instance, so it carries on.
        instance = this;
        stopping = false;
        // Restarted by the system after it killed Glow (no intent then): what the old process knew
        // about the device is gone with it, so read back whether it was around.
        if (intent == null) Background.restore(this);
        // Within seconds of startForegroundService(), whatever happens next.
        if (!show(true)) {
            Background.note(this, "Android would not let the recorder run in the foreground");
            instance = null;
            stopSelf();
            return START_NOT_STICKY;
        }
        sync();
        return START_STICKY;
    }

    /** Does what Background.mode() says. */
    void sync() {
        Background.Mode mode = Background.mode(this);
        if (mode != Background.Mode.RECORD && recorder != null) {
            // On screen again, or connected by itself: the app carries the session on.
            recorder.stop(Background.appHasIt() ? "app" : "off");
            recorder = null;
            synchronized (Background.LOCK) {
                Background.recorder = null;
            }
        }
        if (mode == Background.Mode.NONE) {
            if (!stopping) Background.note(this, Background.appHasIt() ? "recorder stopped: Glow is on screen" : "recorder stopped: no device");
            stopping = true;
            // A start from now on goes through startForegroundService() again.
            instance = null;
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        if (recorder == null) {
            recorder = new Recorder(this, new Handler(thread.getLooper()), events);
            synchronized (Background.LOCK) {
                Background.recorder = recorder;
            }
            recorder.start();
        }
        show(false);
    }

    private final Recorder.Events events = new Recorder.Events() {
        @Override
        public void changed() {
            post(() -> show(false));
        }

        @Override
        public void ended() {
            post(() -> {
                recorder = null;
                synchronized (Background.LOCK) {
                    Background.recorder = null;
                }
                Background.gone(RecorderService.this);
                Background.note(RecorderService.this, "recorder tries again in " + RETRY_MS / 1000 + " s");
                main.removeCallbacks(retry);
                main.postDelayed(retry, RETRY_MS);
            });
        }
    };

    private final Runnable retry = () -> {
        if (instance == this && !stopping) sync();
    };

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Background.note(this, "Glow swiped away from the recent apps");
        // Swiped away from the recent apps: the app's own connection went with its screen.
        Background.appGone(this);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(retry);
        unregisterReceiver(bluetooth);
        if (recorder != null) recorder.stop("off");
        recorder = null;
        synchronized (Background.LOCK) {
            Background.recorder = null;
        }
        if (instance == this) instance = null;
        // Let the recorder close its connection first.
        Handler h = new Handler(thread.getLooper());
        h.post(thread::quitSafely);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** False when Android would not let the service run in the foreground. */
    private boolean show(boolean starting) {
        // A change reported after the service was told to stop would leave a stray notification.
        if (stopping) return true;
        String model = Background.model(this);
        String title;
        String text;
        if (recorder != null && recorder.coolingDown()) {
            title = "Recording the cool-down";
            text = "The " + model + " is cooling down. Glow records it in the background.";
        } else if (recorder != null && recorder.recording()) {
            title = "Recording a session";
            text = "The " + model + " is heating. Glow records it in the background.";
        } else if (recorder != null && recorder.answering()) {
            title = "Connected to the " + model;
            text = "Glow records sessions in the background.";
        } else {
            title = "Waiting for the " + model;
            text = "Glow records sessions in the background.";
        }
        if (!starting && (title + text).equals(shown)) return true;
        shown = title + text;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Background recording", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shown while Glow records sessions with the app closed.");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_glow)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build();
        if (!starting) {
            nm.notify(NOTIFICATION, n);
            return true;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(NOTIFICATION, n);
            }
            return true;
        } catch (RuntimeException e) {
            // ForegroundServiceStartNotAllowedException, say on a restart Android does not count as
            // the companion device's: the device's next sighting starts the recorder again.
            Log.w("GlowBackground", "cannot run in the foreground", e);
            return false;
        }
    }
}
