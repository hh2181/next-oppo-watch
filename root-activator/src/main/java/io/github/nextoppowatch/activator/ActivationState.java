package io.github.nextoppowatch.activator;

import android.content.Context;
import android.content.Intent;
import android.os.Environment;
import android.provider.Settings;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileLock;

import io.github.nextoppowatch.protocol.MagiskPackage;
import io.github.nextoppowatch.protocol.ReleaseAsset;
import io.github.nextoppowatch.protocol.ReleaseDownload;

/** Public state, diagnostics, and launch entry points for the built-in Root activator. */
public final class ActivationState {
    private static final String DIR_NAME = "taproot";
    public static final String BOOTSTRAP_PATH = "/data/local/tmp/r.sh";

    private ActivationState() {}

    static File baseDir(Context c) {
        return new File(c.getFilesDir(), DIR_NAME);
    }

    static File payloadDir(Context c) {
        return new File(baseDir(c), "payload");
    }

    static File stateFile(Context c) {
        return new File(baseDir(c), "state.json");
    }

    static File lockFile(Context c) {
        return new File(baseDir(c), "state.lock");
    }

    public static synchronized JSONObject read(Context c) {
        File dir = baseDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) return new JSONObject();
        try (FileOutputStream lockStream = new FileOutputStream(lockFile(c));
             FileLock lock = lockStream.getChannel().lock()) {
            File file = stateFile(c);
            if (!file.exists()) return new JSONObject();
            return new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            JSONObject failed = new JSONObject();
            try {
                failed.put("status", "STATE_CORRUPT");
                failed.put("nativeStarted", true);
            } catch (Exception ignored) { }
            return failed;
        }
    }

    public static int boot(Context c) throws Exception {
        int n = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (n < 0) throw new IOException("无法读取开机计数，已停止");
        return n;
    }

    public static int bootOrUnknown(Context c) {
        try {
            return boot(c);
        } catch (Exception ignored) {
            return -1;
        }
    }

    static synchronized void save(Context c, JSONObject state) throws Exception {
        File dir = baseDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建激活状态目录");
        try (FileOutputStream lockStream = new FileOutputStream(lockFile(c));
             FileLock lock = lockStream.getChannel().lock()) {
            AtomicFile f = new AtomicFile(stateFile(c));
            FileOutputStream stream = null;
            try {
                stream = f.startWrite();
                stream.write(state.toString(2).getBytes(StandardCharsets.UTF_8));
                f.finishWrite(stream);
                try {
                    File external = c.getExternalFilesDir("diagnostics");
                    if (external != null) {
                        FilesUtil.write(new File(external, "root-activator-state.json"), state.toString(2));
                    }
                } catch (Exception ignored) { }
            } catch (Exception e) {
                if (stream != null) f.failWrite(stream);
                throw e;
            }
        }
    }

    public static boolean isRunning(Context c) {
        JSONObject state = read(c);
        int currentBoot = bootOrUnknown(c);
        return currentBoot >= 0 && state.optInt("boot", -2) == currentBoot
                && "RUNNING".equals(state.optString("status"));
    }

    public static boolean hasVerifiedBootstrapScript() {
        File script = new File(BOOTSTRAP_PATH);
        if (!script.isFile()) return false;
        try {
            return TapRootManifest.R_SH_SHA.equals(FilesUtil.sha(script));
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean isMagiskRuntimeCached(Context c) {
        return MagiskPackage.isBundleReady(payloadDir(c));
    }

    @SuppressWarnings("deprecation")
    static File[] magiskSearchDirs(Context c) {
        File external = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        File appDir = external == null ? new File(c.getFilesDir(), "downloads") : external;
        File publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        return new File[] {
                appDir,
                new File(publicDownloads, "NextOppoWatch"),
                publicDownloads
        };
    }

    public static boolean hasVerifiedMagiskSourceOrCache(Context c) {
        if (isMagiskRuntimeCached(c)) return true;
        return ReleaseDownload.findVerified(ReleaseAsset.MAGISK, magiskSearchDirs(c)) != null;
    }

    public static void ensureMagiskCacheFromApk(Context c, File magiskApk) throws IOException {
        if (isMagiskRuntimeCached(c)) return;
        MagiskPackage.extractVerifiedBundle(magiskApk, payloadDir(c));
    }

    public static String readLatestLog(Context c) {
        JSONObject state = read(c);
        int currentBoot = bootOrUnknown(c);
        if (currentBoot < 0 || state.optInt("boot", -2) != currentBoot) return "";
        String file = state.optString("log");
        if (!file.matches("run-[0-9]+\\.log")) return "";
        try {
            String text = FilesUtil.text(new File(baseDir(c), file));
            return text.length() > 32768 ? text.substring(text.length() - 32768) : text;
        } catch (Exception ignored) {
            return "";
        }
    }

    public static void startActivation(Context c, boolean checkOnly) {
        Intent intent = new Intent(c, EngineService.class).putExtra("checkOnly", checkOnly);
        c.startForegroundService(intent);
    }
}
