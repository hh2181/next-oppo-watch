package io.github.oww211.watchfacemanager;

import android.content.Context;
import android.util.Base64;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Bridges MainActivity to UID-0 ShellEntry via Magisk su + app_process.
 */
final class RootClient {
    static final class Response {
        final boolean ok;
        final JSONObject data;
        final String error;

        Response(boolean ok, JSONObject data, String error) {
            this.ok = ok;
            this.data = data;
            this.error = error;
        }
    }

    private RootClient() {}

    static Response call(Context context, String op, JSONObject params, long timeoutMs) {
        try {
            io.github.nextoppowatch.backend.DeviceCompatibility.requireSupported();
            JSONObject req = params == null ? new JSONObject() : new JSONObject(params.toString());
            req.put("op", op);
            String b64 = Base64.encodeToString(
                req.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);

            String sourceDir = context.getApplicationInfo().sourceDir;
            String command =
                "[ -d /debug_ramdisk/cleanlibs ] && export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs; "
                + "export CLASSPATH=" + shellQuote(sourceDir) + "; "
                + "exec /system/bin/app_process /system/bin "
                + ShellEntry.class.getName() + " " + shellQuote(b64);

            String suBin = new File("/system/xbin/su").exists() ? "/system/xbin/su" : "su";
            Process proc = new ProcessBuilder(suBin, "-c", command).start();
            proc.getOutputStream().close();

            StringBuilder outBuf = new StringBuilder();
            StringBuilder errBuf = new StringBuilder();
            Thread tOut = drainAsync(proc.getInputStream(), outBuf);
            Thread tErr = drainAsync(proc.getErrorStream(), errBuf);

            if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                return new Response(false, null, "Root 后台执行超时 (" + (timeoutMs / 1000) + "s)");
            }
            tOut.join(1000L);
            tErr.join(1000L);

            String stdout = outBuf.toString();
            for (String line : stdout.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith(ShellEntry.RESULT_PREFIX)) {
                    String jsonStr = trimmed.substring(ShellEntry.RESULT_PREFIX.length());
                    JSONObject obj = new JSONObject(jsonStr);
                    if (obj.optBoolean("ok", false)) {
                        return new Response(true, obj.optJSONObject("data"), null);
                    }
                    return new Response(false, null,
                        obj.optString("error", "操作返回失败"));
                }
            }

            int exitCode = proc.exitValue();
            String errTail = errBuf.toString().trim();
            if (exitCode == 13
                    || errTail.toLowerCase(Locale.US).contains("permission denied")
                    || (exitCode != 0 && errTail.isEmpty())) {
                return new Response(false, null,
                    "未取得 Root 权限：请在 Magisk 授权后点「刷新表盘」");
            }
            String combined = errTail.isEmpty() ? stdout.trim() : errTail;
            if (combined.length() > 180) {
                combined = combined.substring(0, 180) + "...";
            }
            return new Response(false, null,
                "后台调用异常 (exit=" + exitCode + "): " + combined);
        } catch (Exception e) {
            String msg = e.getMessage();
            return new Response(false, null, msg == null ? e.getClass().getSimpleName() : msg);
        }
    }

    private static Thread drainAsync(java.io.InputStream in, StringBuilder target) {
        Thread t = new Thread(() -> {
            try {
                String text = WatchfacePaths.readStreamUtf8(in);
                synchronized (target) {
                    target.append(text);
                }
            } catch (Exception ignored) {
            }
        });
        t.start();
        return t;
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
