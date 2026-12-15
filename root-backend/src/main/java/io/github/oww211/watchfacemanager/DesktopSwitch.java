package io.github.oww211.watchfacemanager;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.util.AtomicFile;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import io.github.oww211.watchfacemanager.LauncherDatabase.Generation;

final class DesktopSwitch {
    private static final String PKG = WatchfacePaths.LAUNCHER_PKG;
    private static final String HOME = PKG + "/.Launcher";
    private static final String SQUARE = "com.ss.squarehome2/.MainActivity";
    private static final String[] BRIDGES = {
            "io.github.nextoppowatch.bridge",
            "io.github.oww211.watch4bridge"
    };
    private static final long MIN_BRIDGE_VERSION_CODE = 6L;
    private static final String CLI = "/data/adb/modules/zygisk_vector/cli";
    private static final String INSTALL_PROP = "persist.sys.oplus.install";
    private static final String[] RESETPROP_CANDIDATES = {
            "/debug_ramdisk/resetprop",
            "/sbin/resetprop",
            "/system/xbin/resetprop"
    };
    private static final File PAYLOADS = new File("/data/media/0/Launcher");
    private static final File ROOT = new File("/data/adb/nextoppowatch/launcher");
    private static final File WORK = new File(ROOT, "work");
    private static final File SOURCE = new File(WORK, "source");
    private static final File TARGET = new File(WORK, "target");
    private static final File DE = new File(WatchfacePaths.LAUNCHER_DE_DIR);
    private static final File DBS = new File(DE, "databases");
    private static final File PREFS = new File(DE, "shared_prefs");
    private static final AtomicFile JOURNAL = new AtomicFile(new File(ROOT, "transaction.json"));
    private static final AtomicFile RESULT = new AtomicFile(new File(ROOT, "result.json"));
    private static final Pattern BRIDGE_SCOPE = Pattern.compile("(?m)^" + Pattern.quote(PKG) + "\\s+0[ \\t]*$");
    private static final int FILE_MODE = 0660;
    private static final String SIDEBAR = "sidebar-widgets.json";
    private final PackageManager packages;
    private final ComponentName activity = ComponentName.unflattenFromString(HOME);

    DesktopSwitch(Context context) { packages = context.getPackageManager(); }

    JSONObject dispatch(String operation) throws Exception {
        directory(ROOT);
        directory(new File(WatchfacePaths.WFM_ROOT));
        try (RandomAccessFile handle = new RandomAccessFile(WatchfacePaths.LOCK_FILE, "rw");
             java.nio.channels.FileLock lock = handle.getChannel().tryLock()) {
            if (lock == null) return new JSONObject().put("running", true)
                    .put("message", read(RESULT).optString("message", "桌面操作进行中，请稍候"));
            if ("desktop-status".equals(operation)) return inspect();
            JSONObject journal = read(JOURNAL);
            try {
                if ("desktop-recover".equals(operation)) {
                    if (journal.length() == 0) throw new IOException("暂无待恢复的切换");
                    recover(journal);
                    report("已恢复", "已恢复上次切换");
                } else {
                    if (journal.length() != 0) throw new IOException("请先点「恢复上次切换」");
                    Generation generation = Generation.fromId(operation.substring("desktop-".length()));
                    if (generation == null) throw new IOException("未知桌面版本");
                    switchTo(generation);
                }
            } catch (Exception failure) {
                report("失败", failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage());
                throw failure;
            }
            return inspect();
        }
    }

    private JSONObject inspect() throws Exception {
        JSONObject data = read(RESULT);
        data.put("pending", read(JOURNAL).length() != 0);
        Generation installed = installed();
        data.put("apk", id(installed));
        data.put("home", currentHome());
        File copy = new File(ROOT, "inspect");
        remove(copy);
        directory(copy);
        try {
            LauncherDatabase.copyDatabases(DBS, copy);
            data.put("db", LauncherDatabase.identify(copy, false).id);
        } catch (Exception badDatabase) {
            data.put("db", "");
        } finally {
            remove(copy);
        }
        for (Generation generation : Generation.values()) {
            data.put("file" + generation.id, payload(generation).isFile());
        }
        try {
            data.put("bridge", resolveBridge().state);
        } catch (IOException unavailable) {
            data.put("bridge", "unavailable");
        }
        return data;
    }

    private void switchTo(Generation target) throws Exception {
        report("进行中", "正在校验安装包…");
        Generation before = installed();
        if (before == null) throw new IOException("当前桌面版本不受支持");
        if (!packageExists("com.ss.squarehome2")) throw new IOException("请先安装 SquareLauncher");
        if (findResetprop() == null) throw new IOException("缺少系统开关恢复工具");
        BridgeInfo initialBridge = target == Generation.WATCH_4 ? requireBridge() : new BridgeInfo("", "");
        remove(WORK);
        directory(WORK);
        JSONObject journal = new JSONObject().put("apk", before.id).put("home", currentHome())
                .put("component", packages.getComponentEnabledSetting(activity))
                .put("property", getProperty()).put("bridge", initialBridge.state)
                .put("bridge_pkg", initialBridge.pkg).put("phase", "preparing");
        boolean completed = false;
        try {
            for (Generation generation : Generation.values()) stageApk(generation);
            write(JOURNAL, journal);
            report("进行中", "正在备份桌面数据…");
            park();
            snapshot();
            Generation source = LauncherDatabase.identify(SOURCE, true);
            saveSidebar(source);
            saveGeneration(source);
            File candidate = prepare(target, source);
            journal.put("source", source.id).put("phase", "ready");
            write(JOURNAL, journal);

            report("进行中", "正在安装 " + target.label + "…");
            apply(target, candidate, journal.getString("property"));
            report("进行中", "正在启动并检查桌面…");
            launch(target);
            setHome(HOME);
            report("完成", "已切到 " + target.label);
            completed = true;
        } catch (Exception failure) {
            if (read(JOURNAL).length() != 0) {
                try {
                    recover(journal);
                } catch (Exception recoveryFailure) {
                    IOException pending = new IOException(failure.getMessage()
                            + "，请返回点「恢复上次切换」", failure);
                    pending.addSuppressed(recoveryFailure);
                    throw pending;
                }
                throw new IOException(failure.getMessage() + "，已自动回退原桌面", failure);
            }
            throw failure;
        } finally {
            if (completed) clearTransaction();
            else if (read(JOURNAL).length() == 0) remove(WORK);
        }
    }

    private void recover(JSONObject journal) throws Exception {
        report("进行中", "正在恢复原桌面…");
        restoreProperty(journal.getString("property"));
        park();
        try {
            String originalHome = journal.getString("home");
            if ("ready".equals(journal.getString("phase"))) {
                Generation source = Generation.fromId(journal.getString("source"));
                if (LauncherDatabase.identify(SOURCE, true) != source) throw new IOException("桌面备份已损坏");
                apply(source, SOURCE, journal.getString("property"));
                if (source == Generation.WATCH_3 && "disabled".equals(journal.optString("bridge"))) {
                    BridgeInfo live = resolveBridge();
                    String bridgePkg = journal.optString("bridge_pkg", live.pkg);
                    if ("enabled".equals(live.state) && !bridgePkg.isEmpty() && bridgePkg.equals(live.pkg)) {
                        command(8, CLI, "modules", "disable", bridgePkg);
                    }
                }
                launch(source);
                if (HOME.equals(originalHome)) setHome(HOME);
                else if (originalHome.contains("/") && !originalHome.contains("ResolverActivity")) setHome(originalHome);
            } else {
                // No APK or database replacement has started.
                Generation database;
                try {
                    File probe = new File(WORK, "probe");
                    remove(probe);
                    directory(probe);
                    LauncherDatabase.copyDatabases(DBS, probe);
                    database = LauncherDatabase.identify(probe, true);
                } catch (Exception incompatible) {
                    database = null;
                }
                if (database != null && database == installed() && database.id.equals(journal.getString("apk"))) {
                    restoreComponent(journal.getInt("component"));
                    if (originalHome.contains("/") && !originalHome.contains("ResolverActivity")) setHome(originalHome);
                }
            }
            clearTransaction();
        } catch (Exception failure) {
            try {
                park();
            } catch (Exception fallbackFailure) {
                failure.addSuppressed(fallbackFailure);
            }
            throw failure;
        }
    }

    private void snapshot() throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt != 0) stopLauncher();
            remove(SOURCE);
            directory(SOURCE);
            LauncherDatabase.copyDatabases(DBS, SOURCE);
            for (String name : LauncherDatabase.PREFS) {
                File source = new File(PREFS, name);
                if (source.isFile()) WatchfacePaths.copyFile(source, new File(SOURCE, name));
            }
            if (launcherPid().isEmpty()) return;
        }
        assertStopped();
    }

    private void saveSidebar(Generation generation) throws Exception {
        JSONObject live = sidebar("read");
        File previous = savedGeneration(generation);
        JSONObject old = previous == null ? new JSONObject() : read(new AtomicFile(new File(previous, SIDEBAR)));
        JSONObject selected = new JSONObject();
        for (String id : LauncherDatabase.sidebarIds(SOURCE)) {
            JSONObject entry = live.optJSONObject(id);
            if (entry == null) entry = old.optJSONObject(id);
            if (entry != null) selected.put(id, entry);
        }
        if (selected.length() > 0) write(new AtomicFile(new File(SOURCE, SIDEBAR)), selected);
    }

    private void saveGeneration(Generation generation) throws Exception {
        File fresh = new File(ROOT, "snapshot-" + generation.id + "-" + System.currentTimeMillis());
        directory(fresh);
        File old = savedGeneration(generation);
        for (File file : children(SOURCE)) {
            copySynced(file, new File(fresh, file.getName()));
            try (RandomAccessFile fd = new RandomAccessFile(file, "rw")) { fd.getFD().sync(); }
        }
        syncDirectory(SOURCE);
        syncDirectory(WORK);
        syncDirectory(fresh);
        syncDirectory(ROOT);
        write(snapshotPointer(generation), new JSONObject().put("directory", fresh.getName()));
        if (old != null) remove(old);
    }

    private File prepare(Generation target, Generation source) throws Exception {
        if (target == source) return SOURCE;
        File saved = savedGeneration(target);
        if (saved != null) {
            if (LauncherDatabase.identify(saved, false) != target) throw new IOException("桌面备份版本不符");
            return saved;
        }
        directory(TARGET);
        LauncherDatabase.migrate(SOURCE, TARGET, target);
        File widgets = new File(SOURCE, SIDEBAR);
        if (widgets.isFile()) copySynced(widgets, new File(TARGET, SIDEBAR));
        return TARGET;
    }

    private static AtomicFile snapshotPointer(Generation generation) {
        return new AtomicFile(new File(ROOT, "snapshot-" + generation.id + ".json"));
    }

    private static File savedGeneration(Generation generation) throws Exception {
        String name = read(snapshotPointer(generation)).optString("directory");
        if (name.isEmpty()) return null;
        if (!name.matches("snapshot-" + generation.id + "-[0-9]+")) throw new IOException("桌面备份路径错误");
        File folder = new File(ROOT, name);
        if (!folder.isDirectory()) throw new IOException("桌面备份缺失");
        return folder;
    }

    private void apply(Generation target, File dbSource, String originalProperty) throws Exception {
        if (target == Generation.WATCH_4) {
            BridgeInfo bridge = requireBridge();
            if ("disabled".equals(bridge.state)) {
                command(10, CLI, "modules", "enable", bridge.pkg);
                BridgeInfo after = requireBridge();
                if (!"enabled".equals(after.state) || !bridge.pkg.equals(after.pkg)) {
                    throw new IOException("4 Pro 桥接启用失败");
                }
            }
        }
        if (LauncherDatabase.identify(dbSource, true) != target) throw new IOException("程序与备份版本不符");
        File sidebarDatabase = target == Generation.WATCH_4 ? prepareSidebar(dbSource) : null;
        if (installed() != target) install(target, originalProperty);
        stopLauncher();
        // Install using the existing package's data directories and SELinux labels.
        for (File file : children(dbSource)) {
            String name = file.getName();
            if (!name.endsWith(".db")) continue;
            File source = LauncherDatabase.QUICK_DB.equals(name) && sidebarDatabase != null ? sidebarDatabase : file;
            replace(source, new File(DBS, name), true);
        }
        for (String name : LauncherDatabase.PREFS) {
            File from = new File(dbSource, name);
            File to = new File(PREFS, name);
            delete(new File(PREFS, name + ".bak"));
            if (from.isFile()) replace(from, to, false);
            else delete(to);
        }
        syncDirectory(DBS);
        if (PREFS.isDirectory()) syncDirectory(PREFS);
        assertStopped();
    }

    private File prepareSidebar(File dbSource) throws Exception {
        JSONObject original = read(new AtomicFile(new File(dbSource, SIDEBAR)));
        if (original.length() == 0) return null;
        String encoded = Base64.encodeToString(original.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        JSONObject mapping = sidebar(encoded);
        if (mapping.length() == 0) return null;
        File stage = new File(WORK, "sidebar-remap.db");
        copySynced(new File(dbSource, LauncherDatabase.QUICK_DB), stage);
        LauncherDatabase.remapSidebar(stage, mapping);
        return stage;
    }

    private JSONObject sidebar(String action) throws Exception {
        String apk = packages.getApplicationInfo(WatchfacePaths.SELF_PKG, 0).sourceDir;
        String script = "export CLASSPATH='" + apk.replace("'", "'\\''") + "'\n"
                + "exec /system/bin/app_process /system/bin " + SidebarWidgetEntry.class.getName() + " " + action;
        String output = command(12, "/system/xbin/su", "1000", "-c", script);
        for (String line : output.split("\\r?\\n")) {
            if (line.startsWith(SidebarWidgetEntry.RESULT)) {
                return new JSONObject(line.substring(SidebarWidgetEntry.RESULT.length()));
            }
        }
        throw new IOException("侧栏组件服务未返回绑定状态");
    }

    private void replace(File from, File to, boolean database) throws Exception {
        assertStopped();
        File stage = new File(to.getParentFile(), to.getName() + ".nextoppo");
        copySynced(from, stage);
        Os.chown(stage.getPath(), 1000, 1000);
        Os.chmod(stage.getPath(), FILE_MODE);
        command(5, "chcon", "u:object_r:system_app_data_file:s0", stage.getPath());
        if (database) for (String suffix : LauncherDatabase.SIDECARS) delete(new File(to.getPath() + suffix));
        Os.rename(stage.getPath(), to.getPath());
    }

    private void install(Generation generation, String originalProperty) throws Exception {
        File apk = new File(WORK, generation.apk);
        if (!generation.sha256.equals(WatchfacePaths.sha256Hex(apk))) throw new IOException("安装包校验失败");
        try {
            command(5, "setprop", INSTALL_PROP, "true");
            // A.142 reads stdin when only the size is supplied. Its option parser rejects a trailing dash.
            String result = command(apk, 80, "cmd", "package", "install", "-r", "-d", "--user", "0",
                    "-S", Long.toString(apk.length()));
            if (!result.contains("Success")) throw new IOException("系统拒绝安装：" + result);
        } finally {
            restoreProperty(originalProperty);
        }
        if (installed() != generation) throw new IOException("安装后读取到的 APK 与目标不符");
    }

    private void stageApk(Generation generation) throws Exception {
        File file = payload(generation);
        if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
                || file.length() == 0 || file.length() > 32L * 1024L * 1024L) {
            throw new IOException("请放入 /sdcard/Launcher/" + generation.apk);
        }
        File staged = new File(WORK, generation.apk);
        copySynced(file, staged);
        if (!generation.sha256.equals(WatchfacePaths.sha256Hex(staged))) {
            throw new IOException(generation.apk + " 的 SHA-256 与原签名版本不符");
        }
    }

    private static File payload(Generation generation) { return new File(PAYLOADS, generation.apk); }

    private static String getProperty() throws Exception { return command(5, "getprop", INSTALL_PROP); }

    private static String findResetprop() {
        for (String candidate : RESETPROP_CANDIDATES) {
            if (new File(candidate).canExecute()) return candidate;
        }
        return null;
    }

    private static void restoreProperty(String before) throws Exception {
        if (getProperty().equals(before)) return;
        if (before.isEmpty()) {
            String resetprop = findResetprop();
            if (resetprop == null) throw new IOException("缺少系统开关恢复工具");
            command(5, resetprop, "-p", "--delete", INSTALL_PROP);
        } else {
            command(5, "setprop", INSTALL_PROP, before);
        }
        if (!getProperty().equals(before)) throw new IOException("系统安装开关未恢复");
    }

    private void park() throws Exception {
        if (!SQUARE.equals(currentHome())) setHome(SQUARE);
        command(8, "pm", "disable", "--user", "0", HOME);
        if (packages.getComponentEnabledSetting(activity) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            throw new IOException("无法暂停 OPPO 桌面入口");
        }
        stopLauncher();
    }

    private void restoreComponent(int state) throws Exception {
        if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) command(8, "pm", "enable", "--user", "0", HOME);
        else command(8, "pm", "default-state", "--user", "0", HOME);
    }

    private void launch(Generation generation) throws Exception {
        String start = command(5, "date", "+%m-%d %H:%M:%S.000");
        restoreComponent(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT);
        String result = command(10, "am", "start", "--user", "0", "-n", HOME);
        if (result.contains("Error:")) throw new IOException("桌面无法启动");
        String pid = "";
        int stable = 0;
        for (int i = 0; i < 14; i++) {
            SystemClock.sleep(1000);
            String now = launcherPid();
            String crash = command(5, "logcat", "-b", "crash", "-d", "-T", start, "-v", "brief");
            if (crash.contains("Process: " + PKG + ",")) throw new IOException("桌面启动时发生崩溃");
            if (!now.isEmpty() && now.equals(pid)) stable++;
            else stable = 0;
            pid = now;
            if (stable >= 8 && (generation == Generation.WATCH_3 || hookLoaded(pid, start))) return;
        }
        throw new IOException(generation == Generation.WATCH_4
                ? "未检测到 4 Pro 桥接生效" : "3 Pro 桌面启动不稳定");
    }

    private static boolean hookLoaded(String pid, String start) throws Exception {
        String log = command(5, "logcat", "-b", "all", "--pid", pid, "-d", "-T", start, "-v", "brief");
        if (log.contains("Watch4Bridge: Hook 1B armed")) return true;
        // Vector also saves XposedBridge.log to this boot's module log.
        Pattern line = Pattern.compile("^\\[ .+?\\s+1000:\\s*" + Pattern.quote(pid)
                + ":.*Watch4Bridge: Hook 1B armed.*$", Pattern.MULTILINE);
        for (File file : children(new File("/data/adb/lspd/log"))) {
            if (file.getName().startsWith("modules_") && file.getName().endsWith(".log")
                    && file.length() < 4L * 1024 * 1024
                    && line.matcher(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).find()) return true;
        }
        return false;
    }

    private static final class BridgeInfo {
        final String state;
        final String pkg;

        BridgeInfo(String state, String pkg) {
            this.state = state;
            this.pkg = pkg;
        }
    }

    private BridgeInfo resolveBridge() throws Exception {
        if (!new File(CLI).canExecute() || !ok("pidof", "vectord")) return new BridgeInfo("inactive", "");
        String list = command(6, CLI, "modules", "ls");
        List<String> enabled = new ArrayList<>();
        for (String pkg : BRIDGES) {
            if ("enabled".equals(moduleState(list, pkg))) enabled.add(pkg);
        }
        if (enabled.size() > 1) return new BridgeInfo("conflict", "");
        if (enabled.size() == 1) {
            String active = enabled.get(0);
            if (!isValidBridge(active)) {
                for (String pkg : BRIDGES) {
                    if (!pkg.equals(active) && !moduleState(list, pkg).isEmpty() && isValidBridge(pkg)) {
                        return new BridgeInfo("conflict", "");
                    }
                }
                return new BridgeInfo("missing", "");
            }
            if (!hasValidScope(active)) return new BridgeInfo("scope", active);
            return new BridgeInfo("enabled", active);
        }
        boolean foundValid = false;
        for (String pkg : BRIDGES) {
            if (!"disabled".equals(moduleState(list, pkg)) || !isValidBridge(pkg)) continue;
            foundValid = true;
            if (hasValidScope(pkg)) return new BridgeInfo("disabled", pkg);
        }
        return new BridgeInfo(foundValid ? "scope" : "missing", "");
    }

    @SuppressWarnings("deprecation")
    private boolean isValidBridge(String pkg) throws Exception {
        if (activeApk(pkg) == null) return false;
        try {
            PackageInfo info = packages.getPackageInfo(pkg, 0);
            if (info.applicationInfo == null || !info.applicationInfo.enabled) return false;
            long versionCode = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return versionCode >= MIN_BRIDGE_VERSION_CODE;
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        }
    }

    private static boolean hasValidScope(String pkg) throws Exception {
        String scope = command(6, CLI, "scope", "ls", pkg);
        return BRIDGE_SCOPE.matcher(scope).find() && scope.split("\\r?\\n").length == 3;
    }

    private BridgeInfo requireBridge() throws Exception {
        BridgeInfo bridge = resolveBridge();
        switch (bridge.state) {
            case "enabled":
            case "disabled": return bridge;
            case "inactive": throw new IOException("请先在启动页激活 Zygisk");
            case "conflict": throw new IOException("请在 Vector 关闭多余的桌面桥接");
            case "scope": throw new IOException("请在 Vector 将桌面桥接仅勾选 OPPO 桌面");
            default: throw new IOException("请先安装 0.1.5 及以上版本的桌面桥接");
        }
    }

    private static String moduleState(String list, String module) {
        for (String row : list.split("\\r?\\n")) {
            String[] fields = row.trim().split("\\s+");
            if (fields.length == 3 && module.equals(fields[0])) return fields[2];
        }
        return "";
    }

    private static Generation installed() throws Exception {
        File apk = activeApk(PKG);
        if (apk == null) return null;
        String hash = WatchfacePaths.sha256Hex(apk);
        for (Generation generation : Generation.values()) if (generation.sha256.equals(hash)) return generation;
        return null;
    }

    private static File activeApk(String pkg) throws Exception {
        String output = WatchfacePaths.runCommand("pm", "path", "--user", "0", pkg).stdout.trim();
        if (!output.startsWith("package:/") || output.indexOf('\n') != -1) return null;
        return new File(output.substring("package:".length()));
    }

    private static boolean packageExists(String pkg) throws Exception { return activeApk(pkg) != null; }

    private static String currentHome() throws Exception {
        String output = command(6, "cmd", "package", "resolve-activity", "--brief", "--user", "0",
                "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME");
        return output.substring(output.lastIndexOf('\n') + 1);
    }

    private static void setHome(String component) throws Exception {
        command(12, "cmd", "package", "set-home-activity", "--user", "0", component);
        if (!component.equals(currentHome())) throw new IOException("系统未确认默认桌面：" + component);
    }

    private static String launcherPid() throws Exception {
        WatchfacePaths.CmdResult result = WatchfacePaths.runCommand("pidof", PKG);
        return result.stdout.trim();
    }

    private static void stopLauncher() throws Exception {
        command(8, "am", "force-stop", "--user", "0", PKG);
        SystemClock.sleep(300);
        assertStopped();
    }

    private static void assertStopped() throws Exception {
        if (!launcherPid().isEmpty()) throw new IOException("OPPO 桌面仍在运行，已停止写入数据库");
    }

    private static boolean ok(String... args) throws Exception {
        return WatchfacePaths.runCommand(args).exitCode == 0;
    }

    private static String command(int timeout, String... args) throws Exception { return command(null, timeout, args); }

    private static String command(File input, int timeout, String... args) throws Exception {
        String label = String.join(" ", Arrays.copyOf(args, Math.min(args.length, 2)));
        WatchfacePaths.CmdResult result;
        try {
            result = WatchfacePaths.runCommandWithInput(input, timeout, args);
        } catch (IOException error) {
            throw new IOException(label + " 执行失败：" + error.getMessage(), error);
        }
        String output = result.stdout.trim();
        if (result.exitCode != 0) {
            throw new IOException(label + " 执行失败"
                    + (output.isEmpty() ? "" : "：" + output.substring(0, Math.min(220, output.length()))));
        }
        return output;
    }

    private static void report(String status, String message) throws Exception {
        write(RESULT, new JSONObject().put("status", status).put("message", message));
    }

    private static void clearTransaction() throws Exception {
        JOURNAL.delete();
        syncDirectory(ROOT);
        remove(WORK);
    }

    private static JSONObject read(AtomicFile file) throws Exception {
        if (!file.getBaseFile().isFile() && !new File(file.getBaseFile().getPath() + ".bak").isFile()) {
            return new JSONObject();
        }
        return new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
    }

    private static void write(AtomicFile file, JSONObject value) throws Exception {
        FileOutputStream out = file.startWrite();
        try {
            out.write(value.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
            file.finishWrite(out);
        } catch (Exception error) {
            file.failWrite(out);
            throw error;
        }
        syncDirectory(file.getBaseFile().getParentFile());
    }

    private static void syncDirectory(File folder) throws Exception {
        FileDescriptor fd = Os.open(folder.getPath(), OsConstants.O_RDONLY, 0);
        try { Os.fsync(fd); } finally { Os.close(fd); }
    }

    private static void copySynced(File source, File target) throws Exception {
        WatchfacePaths.copyFile(source, target);
        try (RandomAccessFile fd = new RandomAccessFile(target, "rw")) { fd.getFD().sync(); }
    }

    private static void directory(File path) throws Exception {
        if (!path.isDirectory() && !path.mkdirs()) throw new IOException("无法创建 " + path.getName());
        Os.chmod(path.getPath(), 0700);
    }

    private static File[] children(File path) {
        File[] files = path.listFiles();
        return files == null ? new File[0] : files;
    }

    private static void remove(File path) throws IOException {
        if (Files.isDirectory(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            for (File child : children(path)) remove(child);
        }
        Files.deleteIfExists(path.toPath());
    }

    private static void delete(File file) throws IOException { Files.deleteIfExists(file.toPath()); }

    private static String id(Generation generation) { return generation == null ? "" : generation.id; }
}
