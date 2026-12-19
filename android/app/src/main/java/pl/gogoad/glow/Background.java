package pl.gogoad.glow;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Background recording: who owns the device right now, and the log the recorder writes.
 *
 * While Glow is on screen, the app's own connection (the web layer, through the Bluetooth plugin)
 * has the device to itself. Off screen the web layer stops running, so RecorderService runs for as
 * long as background recording is on: it waits for the device, connects when it is around,
 * alongside the app's connection if there is one (Android lets an app have several connections to a
 * device over one link), and logs what the device sends. It starts when Glow leaves the screen,
 * after the phone starts and after an update (StartReceiver), and when the system says the device
 * came into range (PresenceService), where the system does. The app replays
 * that log through its own drivers when it is back, so the protocols stay written once, in
 * TypeScript.
 *
 * Settings live in their own SharedPreferences file; the log lives in files/background/.
 *
 * Android may kill Glow while it records (memory, battery savers) and restart the service later
 * (START_STICKY) in a new process, where the fields below start empty. So whether the device was
 * around is kept in the settings too, for restore(), and a recording the kill cut off is closed
 * with "E killed" before anything else is written to the log.
 */
final class Background {

    private static final String TAG = "GlowBackground";
    private static final String PREFS = "background";
    /** Above this the recorder starts no new recordings until the app has read the log. */
    private static final long LOG_LIMIT = 16L * 1024 * 1024;

    /** Guards the log files and the hand-over between the recorder and the app. */
    static final Object LOCK = new Object();

    /** What the recorder service should do right now. */
    enum Mode {
        /** Nothing: the service stops. */
        NONE,
        /** Connect and record. */
        RECORD,
    }

    private static boolean visible;
    private static boolean held;
    private static boolean present;
    /** The recorder now running, if any; the app takes the log over from it. */
    static Recorder recorder;

    private Background() {}

    static boolean supported() {
        // Device presence (CompanionDeviceService.onDeviceAppeared) came with Android 12.
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return supported() && prefs(c).getBoolean("enabled", false) && address(c) != null;
    }

    static String address(Context c) {
        return prefs(c).getString("address", null);
    }

    static String name(Context c) {
        return prefs(c).getString("name", "");
    }

    static String kind(Context c) {
        return prefs(c).getString("kind", "");
    }

    /** The model name for notifications, as the app showed it when recording was switched on. */
    static String model(Context c) {
        return prefs(c).getString("model", "device");
    }

    static void save(Context c, boolean on, String address, String name, String kind, String model) {
        // commit, not apply: the service may read them right after.
        SharedPreferences.Editor edit = prefs(c).edit();
        // Switched off: nothing to come back to after a restart.
        if (!on) edit.putBoolean(AROUND, false);
        edit.putBoolean("enabled", on)
            .putString("address", address)
            .putString("name", name)
            .putString("kind", kind)
            .putString("model", model)
            .commit();
    }

    /** Whether the device was around, for a restart in a new process: see restore(). */
    private static final String AROUND = "around";

    /** Holds Background.class. apply() writes it to disk soon, off this thread. */
    private static void persist(Context c) {
        prefs(c).edit().putBoolean(AROUND, present || held).apply();
    }

    /**
     * The system restarted the recorder after it killed Glow. The device was around then and has not
     * been reported gone since, so the recorder connects again: if it is no longer there, the
     * recorder's own timeouts give up on it as on any device that does not answer. The app's
     * connection died with the process, so a device it held counts as present.
     */
    static void restore(Context c) {
        boolean around = enabled(c) && prefs(c).getBoolean(AROUND, false);
        note(c, "Android started the recorder again, device " + (around ? "around" : "not around"));
        synchronized (Background.class) {
            if (around) present = true;
        }
    }

    static synchronized Mode mode(Context c) {
        // Off screen the recorder waits for the device whether it is around or not: Android stops the
        // web layer of an app that is off screen, and does not always say when the device is back.
        return !enabled(c) || visible ? Mode.NONE : Mode.RECORD;
    }

    /** The app came on screen or went off it. */
    static void setVisible(Context c, boolean on) {
        boolean changed;
        synchronized (Background.class) {
            changed = visible != on;
            visible = on;
        }
        if (changed) note(c, on ? "Glow on screen" : "Glow off screen");
        // On screen, the app records any cool-down itself; it says again as it leaves.
        if (on) prefs(c).edit().remove(COOLING_SAID).remove(COOLING_OFF).apply();
        sync(c);
    }

    private static final String COOLING_SAID = "coolingSaid";
    private static final String COOLING_OFF = "coolingOff";

    /**
     * The app is going off screen: `heaterOffAt` is when the heater went off while the app was
     * still recording the cool-down, 0 when it was not. The recorder carries such a cool-down on
     * (see Recorder). Kept in the settings, so a recorder restarted after a kill still knows.
     */
    static void setCooling(Context c, long heaterOffAt) {
        prefs(c).edit().putLong(COOLING_SAID, System.currentTimeMillis()).putLong(COOLING_OFF, heaterOffAt).apply();
        Recorder r;
        synchronized (LOCK) {
            r = recorder;
        }
        if (r != null) r.coolingHint();
    }

    /** { when the app said, heater off or 0 }; { 0, 0 } when it has said nothing since it was last on screen. */
    static long[] cooling(Context c) {
        SharedPreferences p = prefs(c);
        return new long[] { p.getLong(COOLING_SAID, 0), p.getLong(COOLING_OFF, 0) };
    }

    /** The app's own connection came up (true) or ended (false). */
    static void setHeld(Context c, boolean on, boolean stillPresent) {
        synchronized (Background.class) {
            if (held != on) note(c, on ? "Glow's own connection is up" : "Glow's own connection ended" + (stillPresent ? ", device still on" : ""));
            held = on;
            if (!on && stillPresent) present = true;
            persist(c);
        }
        sync(c);
    }

    /** The app is gone (activity destroyed or task swiped away): its connection went with it. */
    static void appGone(Context c) {
        note(c, "Glow's screen closed");
        synchronized (Background.class) {
            if (held) present = true;
            held = false;
            visible = false;
            persist(c);
        }
        sync(c);
    }

    /** The system says the device came into range or left it. */
    static void setPresent(Context c, String address, boolean on) {
        String ours = address(c);
        if (ours == null || address == null || !ours.equalsIgnoreCase(address)) return;
        note(c, "Android: device " + (on ? "appeared" : "disappeared"));
        synchronized (Background.class) {
            present = on;
            persist(c);
        }
        sync(c);
    }

    /** The recorder gave up (see Recorder.Events.ended): gone, with any connection the app still thought it had. */
    static void gone(Context c) {
        synchronized (Background.class) {
            present = false;
            held = false;
            persist(c);
        }
    }

    /** On screen: the app takes over whatever the recorder had. */
    static synchronized boolean appHasIt() {
        return visible;
    }

    /** Starts, changes or stops the service to match mode(). */
    static void sync(Context c) {
        Context app = c.getApplicationContext();
        Mode mode = mode(app);
        RecorderService running = RecorderService.instance;
        if (running != null) {
            running.post(running::sync);
            return;
        }
        if (mode == Mode.NONE) return;
        try {
            Intent intent = new Intent(app, RecorderService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent);
            else app.startService(intent);
            note(app, "starting the recorder");
        } catch (RuntimeException e) {
            // ForegroundServiceStartNotAllowedException and the like: nothing to record with.
            Log.w(TAG, "cannot start the recorder", e);
            note(app, "Android would not start the recorder: " + e.getClass().getSimpleName());
        }
    }

    // The log. One line per entry: "<ms since epoch> <type> ...", see Recorder.

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "background");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private static File current(Context c) {
        return new File(dir(c), "log.txt");
    }

    private static File taken(Context c) {
        return new File(dir(c), "taken.txt");
    }

    static boolean logFull(Context c) {
        return current(c).length() > LOG_LIMIT;
    }

    /** Appends lines to the log. Callers hold LOCK. */
    static void append(Context c, List<String> lines) {
        if (lines.isEmpty()) return;
        closeCutOff(c);
        StringBuilder out = new StringBuilder();
        for (String line : lines) out.append(line).append('\n');
        write(c, out.toString());
    }

    private static void write(Context c, String text) {
        try (OutputStream o = new FileOutputStream(current(c), true)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "cannot write the log", e);
        }
    }

    /** The log was checked for a recording cut off by a kill, once per process. Guarded by LOCK. */
    private static boolean checked;

    /**
     * A recording that was running when Glow was killed has no E line. Before this process writes
     * or hands over the log, it gets one ("E killed", at the time of its last line), so the app
     * replays it as a drop, and a recording the restarted recorder begins starts on a line of its own.
     * Holds LOCK.
     */
    private static void closeCutOff(Context c) {
        if (checked) return;
        checked = true;
        File f = current(c);
        long size = f.length();
        if (size == 0) return;
        // Lines are short: the last few kilobytes hold the last whole one.
        long from = Math.max(0, size - 4096);
        String tail;
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            byte[] buf = new byte[(int) (size - from)];
            in.seek(from);
            in.readFully(buf);
            tail = new String(buf, StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.w(TAG, "cannot read the log", e);
            return;
        }
        StringBuilder out = new StringBuilder();
        // A line the kill cut short is left as it is, ended, for the app to skip.
        boolean whole = tail.endsWith("\n");
        if (!whole) out.append('\n');
        String[] lines = tail.split("\n");
        int last = lines.length - (whole ? 1 : 2);
        // The first piece of the tail may start mid-line.
        String[] parts = last > 0 || (last == 0 && from == 0) ? lines[last].split(" ") : new String[0];
        if (parts.length >= 2 && !parts[1].equals("E")) {
            try {
                long t = Long.parseLong(parts[0]);
                out.append(t).append(" E killed\n");
                Log.i(TAG, "closed a recording cut off at " + t);
            } catch (NumberFormatException e) {
                // Not a line Recorder wrote.
            }
        }
        if (out.length() > 0) write(c, out.toString());
    }

    /**
     * Ends any recording (the app is taking the device over) and hands the log to the app. The log
     * stays on disk until done(), so a replay cut short by a crash is read again next time.
     */
    static String take(Context c) {
        synchronized (LOCK) {
            if (recorder != null) recorder.handOver();
            closeCutOff(c);
            File now = current(c);
            File old = taken(c);
            if (now.exists()) {
                if (old.exists()) {
                    try (InputStream in = new FileInputStream(now); OutputStream o = new FileOutputStream(old, true)) {
                        copy(in, o);
                    } catch (IOException e) {
                        Log.w(TAG, "cannot move the log", e);
                        return "";
                    }
                    //noinspection ResultOfMethodCallIgnored
                    now.delete();
                } else if (!now.renameTo(old)) {
                    return "";
                }
            }
            if (!old.exists()) return "";
            try (InputStream in = new FileInputStream(old)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                copy(in, o);
                return o.toString(StandardCharsets.UTF_8.name());
            } catch (IOException e) {
                Log.w(TAG, "cannot read the log", e);
                return "";
            }
        }
    }

    /** The app has stored what it replayed. */
    static void done(Context c) {
        synchronized (LOCK) {
            //noinspection ResultOfMethodCallIgnored
            taken(c).delete();
        }
    }

    /** Switching background recording off drops what was not read yet, and the journal. */
    static void clear(Context c) {
        synchronized (LOCK) {
            //noinspection ResultOfMethodCallIgnored
            current(c).delete();
            //noinspection ResultOfMethodCallIgnored
            taken(c).delete();
        }
        synchronized (JOURNAL) {
            //noinspection ResultOfMethodCallIgnored
            journalFile(c).delete();
        }
    }

    // The journal: what happened to the recorder and when (the device seen by Android, the recorder
    // started and stopped, Glow ended by Android), so a session that was not recorded can be traced
    // to the step that did not happen. One line per event, "<ms since epoch> <text>"; the newest
    // JOURNAL_LIMIT bytes are kept. Written only while background recording is on; Diagnostics shows it.

    private static final Object JOURNAL = new Object();
    private static final long JOURNAL_LIMIT = 96 * 1024;
    private static final String EXITS_SEEN = "exitsSeen";
    /** This process has written its first lines (its start, and how the ones before it ended). Guarded by JOURNAL. */
    private static boolean introduced;

    private static File journalFile(Context c) {
        return new File(dir(c), "journal.txt");
    }

    /** Adds an event to the journal (and to logcat). Takes no other lock, so it is safe under any. */
    static void note(Context c, String what) {
        Log.i(TAG, what);
        Context app = c.getApplicationContext();
        if (!enabled(app)) return;
        synchronized (JOURNAL) {
            StringBuilder out = new StringBuilder();
            if (!introduced) {
                introduced = true;
                exits(app, out);
                out.append(System.currentTimeMillis()).append(" Glow's process started (").append(Process.myPid()).append(")\n");
            }
            out.append(System.currentTimeMillis()).append(' ').append(what.replace('\n', ' ')).append('\n');
            File f = journalFile(app);
            try (OutputStream o = new FileOutputStream(f, true)) {
                o.write(out.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(TAG, "cannot write the journal", e);
                return;
            }
            if (f.length() > JOURNAL_LIMIT) trim(f);
        }
    }

    /** How Android says Glow's earlier processes ended (Android 11+), each once, at the time it happened. */
    private static void exits(Context c, StringBuilder out) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        ActivityManager am = c.getSystemService(ActivityManager.class);
        if (am == null) return;
        long seen = prefs(c).getLong(EXITS_SEEN, 0);
        long newest = seen;
        List<ApplicationExitInfo> list;
        try {
            list = am.getHistoricalProcessExitReasons(null, 0, 32);
        } catch (RuntimeException e) {
            return;
        }
        // Newest first; the journal reads oldest first.
        for (int i = list.size() - 1; i >= 0; i--) {
            ApplicationExitInfo x = list.get(i);
            // The page's own process (WebView) dies with the app, or with its screen; only Glow's counts here.
            if (x.getTimestamp() <= seen || !c.getPackageName().equals(x.getProcessName())) continue;
            newest = Math.max(newest, x.getTimestamp());
            out.append(x.getTimestamp()).append(" Android: Glow's process ended (").append(x.getPid()).append("): ").append(reason(x));
            out.append(", it was ").append(importance(x.getImportance()));
            if (x.getDescription() != null) out.append(" [").append(x.getDescription().replace('\n', ' ')).append(']');
            out.append('\n');
        }
        if (newest != seen) prefs(c).edit().putLong(EXITS_SEEN, newest).apply();
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.R)
    private static String reason(ApplicationExitInfo x) {
        switch (x.getReason()) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exited by itself";
            case ApplicationExitInfo.REASON_SIGNALED: return "killed (signal " + x.getStatus() + ")";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "killed, the phone was low on memory";
            case ApplicationExitInfo.REASON_CRASH: return "crashed";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "crashed (native)";
            case ApplicationExitInfo.REASON_ANR: return "not responding";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "failed to start";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "a permission changed";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "killed for using too much";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "stopped by the user or an update";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "the user was stopped";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "something it needs died";
            case ApplicationExitInfo.REASON_OTHER: return "killed by the system";
            default: return "reason " + x.getReason();
        }
    }

    private static String importance(int importance) {
        if (importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return "on screen";
        if (importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) return "recording or connected (foreground service)";
        if (importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) return "visible";
        if (importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE) return "kept for the device's presence, recorder not running";
        if (importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) return "in the background";
        return "idle (cached)";
    }

    /** Keeps the newer half, from the start of a line. Holds JOURNAL. */
    private static void trim(File f) {
        try {
            byte[] all;
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                copy(in, o);
                all = o.toByteArray();
            }
            int from = (int) Math.max(0, all.length - JOURNAL_LIMIT / 2);
            while (from < all.length && all[from] != '\n') from++;
            from = Math.min(all.length, from + 1);
            File tmp = new File(f.getPath() + ".tmp");
            try (OutputStream o = new FileOutputStream(tmp)) {
                o.write(all, from, all.length - from);
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (IOException e) {
            Log.w(TAG, "cannot trim the journal", e);
        }
    }

    /** The journal as it is, oldest first. */
    static String journal(Context c) {
        synchronized (JOURNAL) {
            File f = journalFile(c);
            if (!f.exists()) return "";
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                copy(in, o);
                return o.toString(StandardCharsets.UTF_8.name());
            } catch (IOException e) {
                Log.w(TAG, "cannot read the journal", e);
                return "";
            }
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }
}
