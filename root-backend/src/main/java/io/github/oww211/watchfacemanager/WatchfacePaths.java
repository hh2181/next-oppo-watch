package io.github.oww211.watchfacemanager;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Canonical constants, watchface APK/ZIP inspection, path safety guards, and file helpers.
 */
final class WatchfacePaths {
    static final String LAUNCHER_PKG = "com.heytap.wearable.launcher";
    static final String LAUNCHER_ACTIVITY = "com.heytap.wearable.launcher/.Launcher";
    static final String SELF_PKG = "io.github.nextoppowatch.app";
    static final String LAUNCHER_DE_DIR = "/data/user_de/0/com.heytap.wearable.launcher";
    static final String LAUNCHER_DB = LAUNCHER_DE_DIR + "/databases/launcher.db";
    static final String ENGINE_DB = LAUNCHER_DE_DIR + "/databases/engine_watchface.db";
    static final String COMPLICATIONS_DB = LAUNCHER_DE_DIR + "/databases/complications.db";
    static final String LAUNCHER_PREF_XML = LAUNCHER_DE_DIR + "/shared_prefs/launcher_preference.xml";
    static final String ENGINE_WF_DIR = LAUNCHER_DE_DIR + "/files/enginewf";
    static final String SD_WATCHFACE_DIR = "/sdcard/HeyTap/WatchFace";
    static final String WFM_ROOT = "/data/adb/watchfacemanager";
    static final String BACKUP_ROOT = WFM_ROOT + "/backups";
    static final String LOCK_FILE = WFM_ROOT + "/wfm.lock";

    static final String UI_ENGINE_PKG = "com.heytap.wearable.uiengine";
    static final String ENGINE_WF_PREFIX = "com.heytap.wearable.enginewf.";
    static final String ACTION_WATCH_FACE_SERVICE =
        "heytap.wearable.intent.action.watchface.WATCH_FACE_SERVICE";
    static final String CATEGORY_WATCH_FACE =
        "heytap.wearable.intent.category.WATCH_FACE";
    static final String META_PREVIEW = "heytap.wearable.watchface.PREVIEW";
    static final String META_PREVIEW_SMALL = "heytap.wearable.watchface.PREVIEW_SMALL";
    static final String MCU_SETTING_ENTRY = "assets/mcu-496x378/setting.bin";

    static final String SELINUX_SYSTEM_APP_DATA = "u:object_r:system_app_data_file:s0";

    private static final Pattern PKG_PATTERN =
        Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$");
    private static final Pattern BACKUP_NAME_PATTERN =
        Pattern.compile("^[A-Za-z0-9_.-]{1,80}$");

    private WatchfacePaths() {}

    static final class InstalledService {
        String packageName;
        String className;
        String label;
        int previewResId = -1;
        int smallPreviewResId = -1;
        boolean isSystemApp;
        String sourceDir;
        boolean hasMcuAssets;
    }

    static final class EngineZipMeta {
        String packageName;
        long versionCode;
        String versionName;
        String label;
        String labelZhCn;
        String labelZhHk;
        String labelZhTw;
        String previewEntry;
        String previewSmallEntry;
        boolean hasVideos;
    }

    static final class CmdResult {
        final int exitCode;
        final String stdout;
        final String stderr;

        CmdResult(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }

    static String componentKey(String pkg, String cls) {
        return (pkg == null ? "" : pkg) + "/" + (cls == null ? "" : cls);
    }

    static boolean isSafePackageName(String pkg) {
        return pkg != null && PKG_PATTERN.matcher(pkg).matches();
    }

    static boolean isSafeBackupName(String name) {
        return name != null
            && !".".equals(name)
            && !"..".equals(name)
            && BACKUP_NAME_PATTERN.matcher(name).matches();
    }

    static File resolveChildSafe(File rootDir, String childName) throws IOException {
        if (childName == null
            || childName.isEmpty()
            || childName.contains("/")
            || childName.contains("\\")
            || ".".equals(childName)
            || "..".equals(childName)) {
            throw new IOException("非法子路径名称: " + childName);
        }
        String rootCanon = rootDir.getCanonicalPath();
        File child = new File(rootDir, childName);
        String childCanon = child.getCanonicalPath();
        if (!childCanon.startsWith(rootCanon + File.separator)) {
            throw new IOException("路径越界被拒绝: " + childCanon);
        }
        return child;
    }

    static boolean isSystemApplication(ApplicationInfo ai) {
        if (ai == null) {
            return false;
        }
        int mask = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        return (ai.flags & mask) != 0;
    }

    static long getVersionCodeLong(PackageInfo pi) {
        if (pi == null) {
            return -1L;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            return pi.getLongVersionCode();
        }
        return pi.versionCode;
    }

    static boolean apkHasMcuAssets(String apkPath) {
        if (apkPath == null || apkPath.isEmpty()) {
            return false;
        }
        File f = new File(apkPath);
        if (!f.isFile()) {
            return false;
        }
        try (ZipFile zip = new ZipFile(f)) {
            return zip.getEntry(MCU_SETTING_ENTRY) != null;
        } catch (IOException ignored) {
            return false;
        }
    }

    static Map<String, InstalledService> discoverInstalledWatchfaceServices(PackageManager pm) {
        Map<String, InstalledService> result = new LinkedHashMap<>();
        Intent intent = new Intent(ACTION_WATCH_FACE_SERVICE);
        intent.addCategory(CATEGORY_WATCH_FACE);
        int flags = PackageManager.GET_META_DATA | PackageManager.MATCH_DISABLED_COMPONENTS;
        List<ResolveInfo> list = pm.queryIntentServices(intent, flags);
        if (list == null) {
            return result;
        }
        for (ResolveInfo ri : list) {
            if (ri == null || ri.serviceInfo == null) {
                continue;
            }
            ServiceInfo si = ri.serviceInfo;
            if (!isSafePackageName(si.packageName) || si.name == null || si.name.isEmpty()) {
                continue;
            }
            InstalledService item = new InstalledService();
            item.packageName = si.packageName;
            item.className = si.name;
            CharSequence labelSeq = ri.loadLabel(pm);
            String label = labelSeq != null ? labelSeq.toString().trim() : "";
            if (label.isEmpty() && si.applicationInfo != null) {
                CharSequence appSeq = si.applicationInfo.loadLabel(pm);
                label = appSeq != null ? appSeq.toString().trim() : "";
            }
            item.label = label.isEmpty() ? si.packageName : label;
            Bundle meta = si.metaData;
            item.previewResId = meta != null ? meta.getInt(META_PREVIEW, -1) : -1;
            item.smallPreviewResId = meta != null ? meta.getInt(META_PREVIEW_SMALL, -1) : -1;
            item.isSystemApp = isSystemApplication(si.applicationInfo);
            item.sourceDir = si.applicationInfo != null ? si.applicationInfo.sourceDir : null;
            item.hasMcuAssets = apkHasMcuAssets(item.sourceDir);
            result.put(componentKey(item.packageName, item.className), item);
        }
        return result;
    }

    static Map<String, ApplicationInfo> mapInstalledApplications(PackageManager pm) {
        Map<String, ApplicationInfo> map = new HashMap<>();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        if (apps != null) {
            for (ApplicationInfo ai : apps) {
                map.put(ai.packageName, ai);
            }
        }
        return map;
    }

    static JSONObject inspectArchiveApk(PackageManager pm, File apkFile) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("path", apkFile.getAbsolutePath());
            obj.put("name", apkFile.getName());
            obj.put("size", apkFile.length());
            obj.put("mtime", apkFile.lastModified());
            obj.put("kind", "apk");

            int flags = PackageManager.GET_SERVICES | PackageManager.GET_META_DATA;
            PackageInfo pi = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
            if (pi == null || pi.applicationInfo == null) {
                obj.put("valid", false);
                return obj;
            }
            pi.applicationInfo.sourceDir = apkFile.getAbsolutePath();
            pi.applicationInfo.publicSourceDir = apkFile.getAbsolutePath();

            String pkg = pi.packageName;
            String label = "";
            try {
                CharSequence seq = pi.applicationInfo.loadLabel(pm);
                if (seq != null) {
                    label = seq.toString().trim();
                }
            } catch (Exception ignored) {
            }
            if (label.isEmpty()) {
                label = pkg;
            }
            boolean hasServiceHint = false;
            if (pi.services != null) {
                for (ServiceInfo si : pi.services) {
                    if (si == null) {
                        continue;
                    }
                    Bundle m = si.metaData;
                    if (m != null && (m.containsKey(META_PREVIEW) || m.containsKey(META_PREVIEW_SMALL))) {
                        hasServiceHint = true;
                        break;
                    }
                    if (si.name != null && si.name.toLowerCase(Locale.US).contains("watchface")) {
                        hasServiceHint = true;
                        break;
                    }
                }
            }
            boolean hasMcu = apkHasMcuAssets(apkFile.getAbsolutePath());
            obj.put("valid", isSafePackageName(pkg) && hasServiceHint);
            obj.put("packageName", pkg);
            obj.put("label", label);
            obj.put("versionName", pi.versionName == null ? "" : pi.versionName);
            obj.put("versionCode", getVersionCodeLong(pi));
            obj.put("hasMcuAssets", hasMcu);
            obj.put("forbiddenPkg", LAUNCHER_PKG.equals(pkg) || "android".equals(pkg) || SELF_PKG.equals(pkg));
        } catch (Exception e) {
            try {
                obj.put("valid", false);
            } catch (Exception ignored) {
            }
        }
        return obj;
    }

    private static String normalizeImageEntry(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        if (!trimmed.contains("/")) {
            trimmed = "images/" + trimmed;
        }
        int lastSlash = trimmed.lastIndexOf('/');
        String base = lastSlash >= 0 ? trimmed.substring(lastSlash + 1) : trimmed;
        if (!base.contains(".")) {
            trimmed = trimmed + ".png";
        }
        return trimmed;
    }

    static EngineZipMeta parseEngineZip(File zipFile) throws Exception {
        try (ZipFile zf = new ZipFile(zipFile)) {
            ZipEntry infosEntry = zf.getEntry("infos.json");
            if (infosEntry == null) {
                throw new IllegalArgumentException("ZIP 缺少 infos.json");
            }
            // Validate every entry against zip-slip before doing any parsing/IO.
            boolean hasVideos = false;
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (name == null || name.isEmpty() || name.startsWith("/") || name.startsWith("\\")) {
                    throw new SecurityException("非法 ZIP 条目路径: " + name);
                }
                for (String seg : name.replace('\\', '/').split("/")) {
                    if ("..".equals(seg)) {
                        throw new SecurityException("禁止 ZIP 路径穿越条目: " + name);
                    }
                }
                if (!e.isDirectory() && name.startsWith("videos/")) {
                    hasVideos = true;
                }
            }

            String jsonText = readStreamUtf8(zf.getInputStream(infosEntry));
            JSONObject root = new JSONObject(jsonText);
            String pkg = root.optString("packageName", "").trim();
            if (!isSafePackageName(pkg) || !pkg.startsWith(ENGINE_WF_PREFIX)) {
                throw new IllegalArgumentException("非法的引擎表盘包名: " + pkg);
            }

            EngineZipMeta meta = new EngineZipMeta();
            meta.packageName = pkg;
            meta.versionCode = root.optLong("versionCode", 1L);
            meta.versionName = root.optString("versionName", "1.0");
            meta.hasVideos = hasVideos;

            String rawName = root.optString("name", pkg).trim();
            if (rawName.startsWith("@") && rawName.length() > 1) {
                JSONObject loc = root.optJSONObject(rawName.substring(1));
                if (loc != null) {
                    meta.label = loc.optString("en", "").trim();
                    meta.labelZhCn = loc.optString("zh_CN", "").trim();
                    meta.labelZhHk = loc.optString("zh_HK", "").trim();
                    meta.labelZhTw = loc.optString("zh_TW", "").trim();
                }
            } else {
                meta.label = rawName;
                meta.labelZhCn = rawName;
            }
            if (meta.labelZhCn == null || meta.labelZhCn.isEmpty()) {
                meta.labelZhCn = !isEmpty(meta.label) ? meta.label : pkg;
            }
            if (isEmpty(meta.label)) {
                meta.label = meta.labelZhCn;
            }

            String preview = normalizeImageEntry(root.optString("preview", "preview"));
            if (preview != null && zf.getEntry(preview) == null) {
                // Fallback to preview.png or images/preview.png if declared entry differs slightly
                if (zf.getEntry("images/preview.png") != null) {
                    preview = "images/preview.png";
                } else {
                    throw new IllegalArgumentException("ZIP 缺少预览图: " + preview);
                }
            }
            meta.previewEntry = preview;

            String small = normalizeImageEntry(root.optString("previewSmall", ""));
            if (small != null && zf.getEntry(small) == null) {
                small = null;
            }
            meta.previewSmallEntry = small;
            return meta;
        }
    }

    static void safeExtractZip(File zipFile, File destDir) throws IOException {
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IOException("无法创建解压目录: " + destDir);
        }
        String rootCanon = destDir.getCanonicalPath() + File.separator;
        try (ZipFile zf = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            byte[] buf = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name == null || name.isEmpty() || name.startsWith("/") || name.startsWith("\\")) {
                    throw new IOException("非法 ZIP 条目: " + name);
                }
                File out = new File(destDir, name);
                String outCanon = out.getCanonicalPath();
                if (!outCanon.equals(destDir.getCanonicalPath()) && !outCanon.startsWith(rootCanon)) {
                    throw new IOException("ZIP 解压越界: " + name);
                }
                if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) {
                        throw new IOException("无法创建目录: " + out);
                    }
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("无法创建父目录: " + parent);
                }
                try (InputStream in = zf.getInputStream(entry);
                     FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        fos.write(buf, 0, n);
                    }
                }
            }
        }
    }

    static JSONArray scanLocalWatchfaceFiles(PackageManager pm) {
        List<File> candidates = new ArrayList<>();
        Set<String> seenPaths = new HashSet<>();
        String[] roots = {"/sdcard/Download", "/sdcard/Documents", "/sdcard/HeyTap", "/sdcard"};
        for (String r : roots) {
            File dir = new File(r);
            if (dir.isDirectory()) {
                collectWatchfaceFiles(dir, 0, 3, seenPaths, candidates);
            }
        }
        Collections.sort(candidates, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

        JSONArray arr = new JSONArray();
        int count = 0;
        for (File f : candidates) {
            if (count >= 50) {
                break;
            }
            String lower = f.getName().toLowerCase(Locale.US);
            if (lower.endsWith(".apk")) {
                JSONObject info = inspectArchiveApk(pm, f);
                if (info.optBoolean("valid", false) && !info.optBoolean("forbiddenPkg", false)) {
                    arr.put(info);
                    count++;
                }
            } else if (lower.endsWith(".zip")) {
                try {
                    EngineZipMeta meta = parseEngineZip(f);
                    JSONObject obj = new JSONObject();
                    obj.put("path", f.getAbsolutePath());
                    obj.put("name", f.getName());
                    obj.put("size", f.length());
                    obj.put("mtime", f.lastModified());
                    obj.put("kind", "engine_zip");
                    obj.put("valid", true);
                    obj.put("packageName", meta.packageName);
                    obj.put("label", meta.labelZhCn);
                    obj.put("versionName", meta.versionName);
                    obj.put("versionCode", meta.versionCode);
                    obj.put("hasMcuAssets", false);
                    obj.put("hasVideos", meta.hasVideos);
                    arr.put(obj);
                    count++;
                } catch (Exception ignored) {
                    // Non-EngineWF zip archives are skipped silently
                }
            }
        }
        return arr;
    }

    private static void collectWatchfaceFiles(
            File dir, int depth, int maxDepth, Set<String> seen, List<File> out) {
        if (depth > maxDepth) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String name = child.getName();
            if (name.startsWith(".")) {
                continue;
            }
            if (child.isDirectory()) {
                if ("Android".equals(name) || "backups".equals(name)) {
                    continue;
                }
                try {
                    String canon = child.getCanonicalPath();
                    if (seen.add(canon)) {
                        collectWatchfaceFiles(child, depth + 1, maxDepth, seen, out);
                    }
                } catch (IOException ignored) {
                }
            } else if (child.isFile()) {
                String lower = name.toLowerCase(Locale.US);
                if (lower.endsWith(".apk") || lower.endsWith(".zip")) {
                    try {
                        String canon = child.getCanonicalPath();
                        if (seen.add(canon)) {
                            out.add(child);
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        }
    }

    static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }

    static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录: " + parent);
        }
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.getFD().sync();
        }
    }

    static void copyDirContents(File srcDir, File dstDir) throws IOException {
        if (!srcDir.isDirectory()) {
            return;
        }
        if (!dstDir.exists() && !dstDir.mkdirs()) {
            throw new IOException("无法创建目标目录: " + dstDir);
        }
        File[] files = srcDir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            File target = resolveChildSafe(dstDir, f.getName());
            if (f.isDirectory()) {
                copyDirContents(f, target);
            } else if (f.isFile()) {
                copyFile(f, target);
            }
        }
    }

    static void deleteRecursivelySafe(File boundaryDir, File target) throws IOException {
        if (!target.exists()) {
            return;
        }
        String boundaryCanon = boundaryDir.getCanonicalPath();
        String targetCanon = target.getCanonicalPath();
        if (!targetCanon.startsWith(boundaryCanon + File.separator)) {
            throw new SecurityException("禁止越界删除目录: " + targetCanon);
        }
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursivelySafe(boundaryDir, c);
                }
            }
        }
        if (!target.delete()) {
            throw new IOException("删除失败: " + target);
        }
    }

    static String sha256Hex(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    static String readStreamUtf8(InputStream in) throws IOException {
        try (InputStream closeable = in;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = closeable.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static CmdResult runCommand(String... args) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(args).start();
        String out = readStreamUtf8(p.getInputStream());
        String err = readStreamUtf8(p.getErrorStream());
        int code = p.waitFor();
        return new CmdResult(code, out, err);
    }

    static CmdResult runCommandWithInput(File inputFile, int timeoutSeconds, String... args)
            throws IOException, InterruptedException {
        if (inputFile != null && !inputFile.isFile()) {
            throw new IOException("输入文件不存在: " + inputFile.getAbsolutePath());
        }
        // Stream via an anonymous pipe instead of ProcessBuilder.redirectInput(File) so Binder
        // never passes a fuse:file or adb_data_file FD to system_server under SELinux Enforcing.
        Process p = new ProcessBuilder(args).redirectErrorStream(true).start();
        final IOException[] writeError = new IOException[1];
        final boolean[] writeFinished = new boolean[1];
        final IOException[] readError = new IOException[1];
        final String[] outputHolder = new String[] {""};
        Thread writer = null;
        Thread reader = new Thread(() -> {
            try {
                outputHolder[0] = readStreamUtf8(p.getInputStream());
            } catch (IOException e) {
                readError[0] = e;
            }
        }, "cmd-stdout-reader");
        reader.setDaemon(true);
        try {
            reader.start();
            if (inputFile == null) {
                p.getOutputStream().close();
                writeFinished[0] = true;
            } else {
                writer = new Thread(() -> {
                    try (InputStream in = new FileInputStream(inputFile);
                         OutputStream out = p.getOutputStream()) {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            out.write(buf, 0, n);
                        }
                        out.flush();
                        writeFinished[0] = true;
                    } catch (IOException e) {
                        writeError[0] = e;
                    }
                }, "cmd-stdin-writer");
                writer.setDaemon(true);
                writer.start();
            }

            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("命令执行超时 (" + timeoutSeconds + "s)");
            }
            reader.join(2000);
            if (writer != null) {
                writer.join(2000);
            }
            int code = p.exitValue();
            if (readError[0] != null && outputHolder[0].isEmpty()) {
                throw readError[0];
            }
            if (code == 0 && !writeFinished[0] && writeError[0] != null) {
                throw writeError[0];
            }
            return new CmdResult(code, outputHolder[0], "");
        } finally {
            if (p.isAlive()) {
                p.destroyForcibly();
            }
            try {
                p.getOutputStream().close();
            } catch (IOException ignored) {
            }
            if (writer != null && writer.isAlive()) {
                try {
                    writer.join(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (reader.isAlive()) {
                try {
                    reader.join(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    static CmdResult runShell(String script) throws IOException, InterruptedException {
        return runCommand("/system/bin/sh", "-c", script);
    }
}
