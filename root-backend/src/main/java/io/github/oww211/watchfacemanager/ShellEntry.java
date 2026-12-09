package io.github.oww211.watchfacemanager;

import android.content.Context;
import android.os.Looper;
import android.os.Process;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * UID-0 app_process entrypoint executed via Magisk su.
 * Receives a Base64-encoded JSON request and emits WFM_RESULT=<json>.
 */
public final class ShellEntry {
    static final String RESULT_PREFIX = "WFM_RESULT=";

    private ShellEntry() {}

    public static void main(String[] args) {
        JSONObject out = new JSONObject();
        try {
            if (Process.myUid() != 0) {
                throw new SecurityException("需要 UID 0 (Root) 权限，当前 UID=" + Process.myUid());
            }
            io.github.nextoppowatch.backend.DeviceCompatibility.requireSupported();
            if (args == null || args.length == 0 || WatchfacePaths.isEmpty(args[0])) {
                throw new IllegalArgumentException("缺少请求参数");
            }
            if (Looper.myLooper() == null) {
                Looper.prepareMainLooper();
            }
            disableSqliteCompatWalSettingsQuery();
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object thread = atClass.getMethod("systemMain").invoke(null);
            Context ctx = (Context) atClass.getMethod("getSystemContext").invoke(thread);

            String raw = args[0].startsWith("desktop-") ? null
                    : new String(Base64.decode(args[0], Base64.DEFAULT), StandardCharsets.UTF_8);
            JSONObject req = raw == null ? new JSONObject().put("op", args[0]) : new JSONObject(raw);
            String op = req.getString("op");
            JSONObject data = op.startsWith("desktop-") ? new DesktopSwitch(ctx).dispatch(op)
                    : dispatch(ctx, op, req);

            out.put("ok", true);
            out.put("op", op);
            out.put("data", data);
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            try {
                out.put("ok", false);
                String msg = t.getMessage();
                if (msg == null || msg.trim().isEmpty()) {
                    msg = t.getClass().getSimpleName();
                }
                out.put("error", msg);
            } catch (Exception ignored) {
            }
        }
        System.out.println(RESULT_PREFIX + out.toString());
        System.out.flush();
    }

    private static JSONObject dispatch(Context ctx, String op, JSONObject req) throws Exception {
        switch (op) {
            case "inspect":
                return LauncherStore.inspectAll(ctx);
            case "scan-files": {
                JSONArray files = WatchfacePaths.scanLocalWatchfaceFiles(ctx.getPackageManager());
                JSONObject res = new JSONObject();
                res.put("files", files);
                return res;
            }
            case "activate":
                return LauncherStore.activateWatchface(
                    ctx, req.getString("pkg"), req.getString("cls"));
            case "move-more":
                return LauncherStore.moveToMore(
                    ctx, req.getString("pkg"), req.getString("cls"));
            case "restore-main":
                return LauncherStore.restoreToMain(
                    ctx, req.getString("pkg"), req.getString("cls"));
            case "move-slot":
                return LauncherStore.moveSlot(
                    ctx, req.getString("pkg"), req.getString("cls"), req.getInt("delta"));
            case "register":
                return LauncherStore.registerInstalledWatchface(
                    ctx, req.getString("pkg"), req.getString("cls"),
                    req.optBoolean("activate", false), false);
            case "install-apk":
                return LauncherStore.installApkFile(
                    ctx, req.getString("path"), req.optBoolean("activate", false));
            case "install-zip":
                return LauncherStore.installEngineZip(
                    ctx, req.getString("path"), req.optBoolean("activate", false));
            case "uninstall":
                return LauncherStore.uninstallWatchface(
                    ctx, req.getString("pkg"), req.getString("cls"));
            case "backup":
                return LauncherStore.createManualBackup(
                    ctx, req.optString("reason", "manual"));
            case "restore-backup":
                return LauncherStore.restoreBackup(ctx, req.getString("name"));
            default:
                throw new IllegalArgumentException("未知操作: " + op);
        }
    }

    private static void disableSqliteCompatWalSettingsQuery() {
        try {
            Class<?> cls = Class.forName("android.database.sqlite.SQLiteCompatibilityWalFlags");
            try {
                java.lang.reflect.Method init = cls.getDeclaredMethod("init", String.class);
                init.setAccessible(true);
                init.invoke(null, "");
            } catch (Exception ignored) {
            }
            java.lang.reflect.Field fInit = cls.getDeclaredField("sInitialized");
            fInit.setAccessible(true);
            fInit.setBoolean(null, true);
        } catch (Exception ignored) {
        }
    }
}
