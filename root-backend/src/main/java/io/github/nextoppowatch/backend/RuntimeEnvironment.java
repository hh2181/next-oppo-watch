package io.github.nextoppowatch.backend;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import io.github.nextoppowatch.protocol.RuntimeStatus;
import io.github.nextoppowatch.protocol.VectorPackage;

public final class RuntimeEnvironment {
    private static final String SU = "/system/xbin/su";
    private static final int MAX_LOG_BYTES = 128 * 1024;
    private final Context context;

    public RuntimeEnvironment(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean hasSu() {
        return DeviceCompatibility.isSupported() && new File(SU).exists();
    }

    public RuntimeStatus read() throws IOException, InterruptedException {
        return RuntimeStatus.parse(run("status"));
    }

    public void activate() throws IOException, InterruptedException {
        run("activate");
    }

    public String readLog() throws IOException, InterruptedException {
        return run("log");
    }

    public String deployVector(File magiskApk, File vectorZip) throws IOException, InterruptedException {
        DeviceCompatibility.requireSupported();
        if (!hasSu()) throw new IOException("请先在「启动」页激活 Root");
        File stage = new File(context.getCacheDir(), "vector-deploy");
        deleteRecursively(stage);
        if (!stage.mkdirs()) throw new IOException("无法创建 Vector 暂存目录");
        try {
            byte[] activateBytes = readAssetScript("vector-activate.sh").getBytes(StandardCharsets.UTF_8);
            if (!VectorPackage.ACTIVATE_SCRIPT_SHA256.equals(VectorPackage.sha256Hex(activateBytes))) {
                throw new IOException("内置激活脚本校验未通过");
            }
            writeBytes(new File(stage, "activate.sh"), activateBytes);
            VectorPackage.extractVerifiedStub(magiskApk, new File(stage, "stub.apk"));
            copyFile(magiskApk, new File(stage, "magisk.apk"));
            VectorPackage.extractVerifiedVector(
                    vectorZip, new File(stage, "zygisk_vector"), VectorPackage.randomDevPath());
            String deployScript = readAssetScript("deploy-vector.sh");
            String output = root(
                    "set -- " + quote(stage.getAbsolutePath()) + "\n" + deployScript,
                    false, 90);
            boolean ok = false;
            String magiskApp = "";
            String manager = "";
            for (String line : output.split("\\r?\\n")) {
                if ("NOW_VECTOR_DEPLOY=ok".equals(line.trim())) ok = true;
                else if (line.startsWith("NOW_MAGISK_APP=")) {
                    magiskApp = line.substring("NOW_MAGISK_APP=".length()).trim();
                } else if (line.startsWith("NOW_VECTOR_MANAGER=")) {
                    manager = line.substring("NOW_VECTOR_MANAGER=".length()).trim();
                }
            }
            if (!ok) {
                throw new IOException(output.isEmpty() ? "Vector 部署未返回完成状态" : output);
            }
            boolean installedMagisk = "installed".equals(magiskApp);
            boolean installedManager = "installed".equals(manager);
            if (installedMagisk && installedManager) {
                return "部署完成并已安装 Magisk 30.7 与 Vector 管理器，请返回「启动」页激活";
            }
            if (installedMagisk) return "部署完成并已安装 Magisk 30.7，请返回「启动」页激活";
            if (installedManager) return "部署完成并已安装 Vector 管理器，请返回「启动」页激活";
            return "部署完成，请返回「启动」页激活";
        } finally {
            deleteRecursively(stage);
        }
    }

    public String installCompanionBridge() throws IOException, InterruptedException {
        DeviceCompatibility.requireSupported();
        if (!hasSu()) throw new IOException("请先在「启动」页激活 Root");
        File stage = new File(context.getCacheDir(), "bridge-install");
        deleteRecursively(stage);
        if (!stage.mkdirs()) throw new IOException("无法创建桥接暂存目录");
        File apk = new File(stage, "next-watch4-bridge.apk");
        try {
            try (InputStream in = context.getAssets().open("companion/next-watch4-bridge.apk");
                 FileOutputStream out = new FileOutputStream(apk)) {
                byte[] buffer = new byte[32768];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                out.getFD().sync();
            }
            if (!apk.isFile() || apk.length() <= 0) {
                throw new IOException("内置桌面桥接包缺失或为空");
            }
            String script = "set -eu\n"
                    + "apk=" + quote(apk.getAbsolutePath()) + "\n"
                    + "[ -f \"$apk\" ] || { echo '内置桌面桥接包缺失' >&2; exit 1; }\n"
                    + "size=$(wc -c < \"$apk\" | tr -d ' \\n')\n"
                    + "out=$(cat \"$apk\" 2>/dev/null | cmd package install -r --user 0 -S \"$size\" 2>&1 || true)\n"
                    + "case \"$out\" in\n"
                    + "  *Success*) printf 'NOW_BRIDGE_INSTALL=installed\\n' ;;\n"
                    + "  *INSTALL_FAILED_VERSION_DOWNGRADE*) printf 'NOW_BRIDGE_INSTALL=newer\\n' ;;\n"
                    + "  *INSTALL_FAILED_UPDATE_INCOMPATIBLE*) printf '本机已有不同签名的桌面桥接，请先卸载旧版 io.github.nextoppowatch.bridge 后重试\\n' >&2; exit 1 ;;\n"
                    + "  *) printf '桌面桥接安装失败：%s\\n' \"$out\" >&2; exit 1 ;;\n"
                    + "esac\n";
            String output = root(script, false, 60);
            for (String line : output.split("\\r?\\n")) {
                if ("NOW_BRIDGE_INSTALL=installed".equals(line.trim())) {
                    return "桌面桥接已安装，请在 Vector 管理器中仅勾选 OPPO 桌面";
                }
                if ("NOW_BRIDGE_INSTALL=newer".equals(line.trim())) {
                    return "本机已安装更新版本的桌面桥接";
                }
            }
            throw new IOException(output.isEmpty() ? "桌面桥接安装未返回完成状态" : output);
        } finally {
            deleteRecursively(stage);
        }
    }

    public JSONObject readDesktop() throws Exception {
        String response = root(desktopCommand("status"));
        for (String line : response.split("\r?\n")) {
            if (!line.startsWith("WFM_RESULT=")) continue;
            JSONObject result = new JSONObject(line.substring("WFM_RESULT=".length()));
            if (result.optBoolean("ok")) return result.getJSONObject("data");
            throw new IOException(result.optString("error", "桌面状态读取失败"));
        }
        throw new IOException("桌面后台未返回状态");
    }

    public void switchDesktop(String target) throws Exception {
        if (!"3".equals(target) && !"4".equals(target) && !"recover".equals(target)) {
            throw new IllegalArgumentException("未知桌面操作");
        }
        // The same process continues if Android stops the foreground activity.
        root("/system/bin/nohup /system/bin/sh -c " + quote(desktopCommand(target))
                + " </dev/null >/dev/null 2>&1 &");
    }

    private String desktopCommand(String action) {
        return "[ ! -d /debug_ramdisk/cleanlibs ] || export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\n"
                + "export CLASSPATH=" + quote(context.getApplicationInfo().sourceDir) + "\n"
                + "exec /system/bin/app_process /system/bin io.github.oww211.watchfacemanager.ShellEntry desktop-" + action;
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }

    private String run(String action) throws IOException, InterruptedException {
        String script = readAssetScript("runtime-environment.sh");
        return root("set -- " + action + "\n" + script, "log".equals(action), 22);
    }

    private String readAssetScript(String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static void writeBytes(File target, byte[] data) throws IOException {
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(data);
            out.getFD().sync();
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        try (InputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[32768];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            out.getFD().sync();
        }
    }

    private static void deleteRecursively(File target) {
        if (target == null || !target.exists()) return;
        File[] children = target.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        target.delete();
    }

    private String root(String command) throws IOException, InterruptedException {
        return root(command, false, 22);
    }

    private String root(String command, boolean preserveLog, int timeoutSeconds)
            throws IOException, InterruptedException {
        DeviceCompatibility.requireSupported();
        if (!hasSu()) throw new IOException("请先在「启动」页激活 Root");
        Process process = new ProcessBuilder(SU, "--mount-master", "-c", command)
                .redirectErrorStream(true).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int limit = preserveLog ? MAX_LOG_BYTES : 16384;
        try {
            process.getOutputStream().close();
            Thread reader = new Thread(() -> {
                try (InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    int size;
                    while ((size = in.read(buffer)) != -1) {
                        int keep = Math.min(size, limit + 1 - output.size());
                        if (keep > 0) output.write(buffer, 0, keep);
                    }
                } catch (IOException ignored) {
                    // The shell may exit as the Android framework restarts.
                }
            }, "read-root-status");
            reader.start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("等待 Root 操作超时，请在 Magisk 中允许 NextOPPO Watch");
            }
            reader.join(1000);
            if (reader.isAlive()) throw new IOException("Root 状态输出未结束，请重新读取");
            if (output.size() > limit) throw new IOException("输出超过读取上限");
            String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                throw new IOException(text.trim().isEmpty() ? "Root 请求未获准，请检查 Magisk 授权" : text.trim());
            }
            return preserveLog ? text : text.trim();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
