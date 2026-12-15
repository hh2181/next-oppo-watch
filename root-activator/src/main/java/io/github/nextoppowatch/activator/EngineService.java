package io.github.nextoppowatch.activator;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class EngineService extends Service {
    private static final String CHANNEL = "root_activation";
    private volatile boolean busy;
    private volatile boolean finished;
    private JSONObject state;
    private JSONObject previous;
    private File logFile;
    private PowerManager.WakeLock wake;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> {
        synchronized (this) {
            if (finished) return;
            try {
                state.put("status", "FAILED");
                state.put("phase", "任务超时，已停止");
                state.put("message", "请查看日志；本次不会自动重试");
                ActivationState.save(this, state);
            } catch (Exception ignored) { }
            finished = true;
        }
        if (wake != null && wake.isHeld()) wake.release();
        android.os.Process.killProcess(android.os.Process.myPid());
    };

    @Override public IBinder onBind(Intent i) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (busy) return START_NOT_STICKY;
        busy = true;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Root 激活进度", NotificationManager.IMPORTANCE_LOW));
        startForeground(101, notification("正在检查"));
        boolean checkOnly = intent == null || intent.getBooleanExtra("checkOnly", false);
        new Thread(() -> execute(checkOnly), "root-activation-worker").start();
        return START_NOT_STICKY;
    }

    private Notification notification(String message) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_activator_notify)
                .setContentTitle("NextOPPO Watch · Root 激活")
                .setContentText(message)
                .setOngoing(true);
        if (launch != null) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.setContentIntent(pi);
        }
        return builder.build();
    }

    private void execute(boolean checkOnly) {
        File baseDir = ActivationState.baseDir(this);
        if (!baseDir.isDirectory() && !baseDir.mkdirs()) {
            stopForeground(true);
            busy = false;
            stopSelf();
            return;
        }
        try (FileOutputStream lockFile = new FileOutputStream(new File(baseDir, "activation.lock"));
             FileLock lock = lockFile.getChannel().tryLock()) {
            if (lock == null) throw new IOException("已有任务正在执行");
            previous = ActivationState.read(this);
            state = new JSONObject();
            int currentBoot = ActivationState.boot(this);
            state.put("boot", currentBoot);
            state.put("attempt", UUID.randomUUID().toString());
            state.put("status", "RUNNING");
            state.put("phase", "准备中");
            state.put("progress", 0);
            if ("STATE_CORRUPT".equals(previous.optString("status"))) {
                throw new IOException("执行记录损坏，拒绝开始新任务");
            }
            state.put("nativeStarted", previous.optBoolean("nativeStarted") && previous.optInt("boot", -2) == currentBoot);
            state.put("checkOnly", checkOnly);
            if (previous.optInt("boot", -2) == currentBoot
                    && previous.has("wifiInitial") && !previous.optBoolean("wifiRestored")) {
                state.put("wifiInitial", previous.getBoolean("wifiInitial"));
                state.put("wifiRestored", false);
            }
            logFile = new File(baseDir, "run-" + System.currentTimeMillis() + ".log");
            state.put("log", logFile.getName());
            ActivationState.save(this, state);
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":activate");
            wake.acquire(195000);
            timer.postDelayed(timeout, 180000);
            log("手动任务开始；不注册开机自启；不自动重启");
            Materials materials = new Materials(this);
            new RootEngine(this, materials).run(checkOnly);
        } catch (Throwable e) {
            try {
                log(e.getClass().getSimpleName() + ": " + e.getMessage());
                synchronized (this) {
                    if (state == null) state = new JSONObject();
                    state.put("status", "FAILED");
                    state.put("phase", "已停止");
                    state.put("message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                    int currentBoot = ActivationState.bootOrUnknown(this);
                    if (previous != null && "STATE_CORRUPT".equals(previous.optString("status"))) {
                        state.put("nativeStarted", true);
                        if (currentBoot >= 0) state.put("boot", currentBoot);
                    }
                    if (previous != null && previous.optBoolean("nativeStarted")
                            && previous.optInt("boot", -2) == currentBoot) {
                        state.put("nativeStarted", true);
                    }
                    ActivationState.save(this, state);
                }
            } catch (Exception ignored) { }
        } finally {
            finished = true;
            timer.removeCallbacks(timeout);
            if (wake != null && wake.isHeld()) wake.release();
            stopForeground(true);
            busy = false;
            stopSelf();
        }
    }

    synchronized void assertMayWrite() throws Exception {
        if ("STATE_CORRUPT".equals(previous.optString("status"))) {
            throw new IOException("执行记录无法读取，拒绝开始写入");
        }
        if (previous.optBoolean("nativeStarted") && previous.optInt("boot", -2) == ActivationState.boot(this)) {
            throw new IOException("本次开机已有写入记录；请正常重启后再试");
        }
    }

    synchronized void markNativeStarted() throws Exception {
        if (!state.optBoolean("nativeStarted")) {
            state.put("nativeStarted", true);
            ActivationState.save(this, state);
        }
    }

    synchronized boolean ownsPreviousWrites() throws Exception {
        return previous.optBoolean("nativeStarted") && previous.optInt("boot", -2) == ActivationState.boot(this);
    }

    synchronized void markEntryVerified() throws Exception {
        state.put("entryVerified", true);
        ActivationState.save(this, state);
    }

    synchronized Boolean previousWifiToRestore() {
        try {
            return previous.optInt("boot", -2) == ActivationState.boot(this)
                    && previous.has("wifiInitial") && !previous.optBoolean("wifiRestored")
                    ? previous.getBoolean("wifiInitial") : null;
        } catch (Exception e) {
            return null;
        }
    }

    synchronized void rememberWifi(boolean initial) throws Exception {
        state.put("wifiInitial", initial);
        state.put("wifiRestored", false);
        ActivationState.save(this, state);
    }

    synchronized void wifiRestored() throws Exception {
        state.put("wifiRestored", true);
        ActivationState.save(this, state);
    }

    synchronized void phase(String phase, int progress) throws Exception {
        if (finished) throw new IOException("任务已结束");
        state.put("phase", phase);
        state.put("progress", progress);
        ActivationState.save(this, state);
        getSystemService(NotificationManager.class).notify(101, notification(phase));
        log(phase);
    }

    synchronized void log(String line) throws Exception {
        if (logFile == null) return;
        String entry = SystemClock.elapsedRealtime() + " " + line + "\n";
        try (FileOutputStream out = new FileOutputStream(logFile, true)) {
            out.write(entry.getBytes(StandardCharsets.UTF_8));
        }
        try {
            File external = getExternalFilesDir("diagnostics");
            if (external != null) {
                try (FileOutputStream out = new FileOutputStream(new File(external, logFile.getName()), true)) {
                    out.write(entry.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) { }
    }

    synchronized void compatibility(String result, String message) throws Exception {
        state.put("compatibility", result);
        state.put("compatibilityMessage", message);
        ActivationState.save(this, state);
        log(message);
    }

    synchronized void ready(String message, boolean authorized) throws Exception {
        state.put("status", authorized ? "READY" : "READY_NEEDS_GRANT");
        state.put("phase", message);
        state.put("message", message);
        state.put("progress", 100);
        state.put("appSuVerified", authorized);
        ActivationState.save(this, state);
        log(message);
    }

    synchronized void checked(String message) throws Exception {
        if (previous.optBoolean("nativeStarted") && previous.optInt("boot", -2) == ActivationState.boot(this)) {
            state.put("nativeStarted", true);
        }
        state.put("status", "CHECKED");
        state.put("phase", message);
        state.put("message", message);
        state.put("progress", 100);
        ActivationState.save(this, state);
        log(message);
    }
}
