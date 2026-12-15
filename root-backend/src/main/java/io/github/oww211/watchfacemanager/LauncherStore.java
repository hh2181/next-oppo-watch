package io.github.oww211.watchfacemanager;

import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.system.Os;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Locked UID-0 manager for HeyLauncher SQLite databases, SharedPreferences XML,
 * EngineWF assets, APK watchface registration, and atomic backup/restore.
 */
final class LauncherStore {
    private static final String PREF_PRESENT = "sp_present_watch_face";
    private static final String PREF_NOT_TRY = "sp_present_not_try_watch_face";
    private static final int MAX_BACKUPS = 15;

    private static final String[] REQUIRED_WF_COLS = {
        "_id", "label", "package_name", "class_name",
        "preview_res_id", "small_preview_res_id", "position", "style_index",
        "last_delete_time", "wf_type", "preview_path", "preview_path_small",
        "send_resource_completed", "is_engine", "pay_state"
    };

    private static final String[] REQUIRED_ENGINE_COLS = {
        "watchface_pkg", "engine_pkg", "label", "label_zh_cn", "label_zh_hk",
        "label_zh_tw", "preview_path", "preview_path_small", "version_code",
        "version_name", "install_time", "update_time"
    };

    private LauncherStore() {}

    private enum Desktop {
        WATCH_3("Watch 3 Pro", 8, 8, "985487df08c310a42fe84946aee5734a",
            "031480c4a6f93abd0b2f656f9cc32cd4", 4, "8ee430e5cd11b8867ae581698ba54bdc"),
        WATCH_4("Watch 4 Pro", 31, 10, "f8ac1e8119d4d87da115261c01cb919e",
            "4de60ef9aa32686ce2fa961d04385ea4", 5, "bc1b233a0ab23de8051fede2cc1a13b4");

        final String name;
        final int maxActiveSlots;
        final int launcherVersion;
        final String launcherIdentity;
        final String engineIdentity;
        final int complicationsVersion;
        final String complicationsIdentity;

        Desktop(String name, int maxActiveSlots, int launcherVersion, String launcherIdentity,
                String engineIdentity, int complicationsVersion, String complicationsIdentity) {
            this.name = name;
            this.maxActiveSlots = maxActiveSlots;
            this.launcherVersion = launcherVersion;
            this.launcherIdentity = launcherIdentity;
            this.engineIdentity = engineIdentity;
            this.complicationsVersion = complicationsVersion;
            this.complicationsIdentity = complicationsIdentity;
        }

        static Desktop forVersion(long code) {
            if (code == 20002) return WATCH_4;
            if (code >= 30000 && code < 40000) return WATCH_3;
            return null;
        }
    }

    static final class CompatReport {
        boolean ok;
        Desktop desktop;
        long launcherVersionCode;
        String launcherVersionName = "";
        int launcherUid = 1000;
        String message = "";
    }

    static final class Row {
        long id;
        String label;
        String packageName;
        String className;
        int previewResId;
        int smallPreviewResId;
        int position;
        int styleIndex;
        long lastDeleteTime;
        int wfType;
        String previewPath;
        String previewPathSmall;
        Integer sendResourceCompleted;
        int isEngine;
        int payState;

        String componentKey() {
            return WatchfacePaths.componentKey(packageName, className);
        }
    }

    interface LauncherTransaction {
        String run(
                Context ctx,
                SQLiteDatabase launcherDb,
                SQLiteDatabase engineDb,
                SQLiteDatabase compDb,
                Document prefDoc,
                CompatReport compat) throws Exception;
    }

    static CompatReport checkCompat(Context ctx) {
        CompatReport report = new CompatReport();
        PackageManager pm = ctx.getPackageManager();
        try {
            PackageInfo pi = pm.getPackageInfo(WatchfacePaths.LAUNCHER_PKG, 0);
            report.launcherVersionCode = WatchfacePaths.getVersionCodeLong(pi);
            report.launcherVersionName = pi.versionName == null ? "" : pi.versionName;
            if (pi.applicationInfo != null) {
                report.launcherUid = pi.applicationInfo.uid;
            }
        } catch (Exception e) {
            report.message = "未检测到系统桌面 (" + WatchfacePaths.LAUNCHER_PKG + ")";
            return report;
        }
        report.desktop = Desktop.forVersion(report.launcherVersionCode);
        if (report.desktop == null) {
            report.message = "此桌面版本尚未适配，当前 versionCode="
                + report.launcherVersionCode;
            return report;
        }
        File dbFile = new File(WatchfacePaths.LAUNCHER_DB);
        File prefFile = new File(WatchfacePaths.LAUNCHER_PREF_XML);
        if (!dbFile.isFile() || !prefFile.isFile()) {
            report.message = "找不到桌面核心数据文件 (launcher.db 或 launcher_preference.xml)";
            return report;
        }
        try {
            validateDatabases(dbFile.getParentFile(), report.desktop);
        } catch (Exception e) {
            report.message = "桌面数据库结构校验失败，已阻止修改: " + e.getMessage();
            return report;
        }
        report.ok = true;
        report.message = report.desktop.name + " 桌面校验通过 (" + report.launcherVersionName + ")";
        return report;
    }

    private static void validateDatabases(File directory, Desktop desktop) throws Exception {
        boolean watch4 = desktop == Desktop.WATCH_4;
        validateSchemaReadOnly(new File(directory, "launcher.db"), "watch_face_info",
            REQUIRED_WF_COLS, desktop.launcherVersion, desktop.launcherIdentity,
            watch4 ? new String[] {"is_warning", "file_unique", "is_edit"} : new String[0]);
        File engine = new File(directory, "engine_watchface.db");
        if (engine.isFile() && engine.length() > 0) {
            validateSchemaReadOnly(engine, "engine_watchface_info", REQUIRED_ENGINE_COLS,
                2, desktop.engineIdentity, watch4 ? "is_edit" : "pay_state");
        }
        File complications = new File(directory, "complications.db");
        if (complications.isFile() && complications.length() > 0) {
            validateSchemaReadOnly(complications, "complications",
                new String[] {"watch_face_component", "initDefault"}, desktop.complicationsVersion,
                desktop.complicationsIdentity,
                watch4 ? new String[] {"replace_mode", "replace_id"} : new String[0]);
        }
    }

    private interface DbConsumer {
        void accept(SQLiteDatabase db) throws Exception;
    }

    private static void withReadOnlyDbCopy(File dbFile, DbConsumer consumer) throws Exception {
        ensureRootDirs();
        File tmpDir = new File(WatchfacePaths.WFM_ROOT, "tmp");
        File tmp = File.createTempFile("wfm_", ".db", tmpDir);
        try {
            WatchfacePaths.copyFile(dbFile, tmp);
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
                    tmp.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                consumer.accept(db);
            }
        } finally {
            tmp.delete();
        }
    }

    private static void validateSchemaReadOnly(
            File dbFile, String tableName, String[] requiredCols, int version, String expectedIdentity,
            String... additionalColumns)
            throws Exception {
        withReadOnlyDbCopy(dbFile, db -> validateOpenDb(
            db, dbFile.getName(), tableName, requiredCols, version, expectedIdentity, additionalColumns));
    }

    private static void validateOpenDb(
            SQLiteDatabase db, String label, String tableName, String[] requiredCols,
            int version, String expectedIdentity, String... additionalColumns) {
        assertIntegrity(db, label);
        if (db.getVersion() != version || !expectedIdentity.equals(queryIdentityHash(db))) {
            throw new IllegalStateException(label + " 版本或结构不匹配");
        }
        assertTableColumns(db, tableName, requiredCols);
        assertTableColumns(db, tableName, additionalColumns);
    }

    private static void assertIntegrity(SQLiteDatabase db, String label) {
        try (Cursor c = db.rawQuery("PRAGMA integrity_check", null)) {
            if (!c.moveToFirst() || !"ok".equalsIgnoreCase(c.getString(0))) {
                throw new IllegalStateException(label + " integrity_check 失败");
            }
        }
    }

    private static void assertTableColumns(
            SQLiteDatabase db, String tableName, String[] required) {
        Set<String> cols = new HashSet<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(" + tableName + ")", null)) {
            int nameIdx = c.getColumnIndex("name");
            while (c.moveToNext()) {
                cols.add(c.getString(nameIdx));
            }
        }
        for (String req : required) {
            if (!cols.contains(req)) {
                throw new IllegalStateException(tableName + " 缺少字段: " + req);
            }
        }
    }

    private static String queryIdentityHash(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery(
                "SELECT identity_hash FROM room_master_table WHERE id=42 LIMIT 1", null)) {
            if (c.moveToFirst()) {
                return c.getString(0);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    static JSONObject inspectAll(Context ctx) throws Exception {
        ensureRootDirs();
        CompatReport compat = new CompatReport();
        PackageManager pm = ctx.getPackageManager();
        try {
            PackageInfo pi = pm.getPackageInfo(WatchfacePaths.LAUNCHER_PKG, 0);
            compat.launcherVersionCode = WatchfacePaths.getVersionCodeLong(pi);
            compat.launcherVersionName = pi.versionName == null ? "" : pi.versionName;
            if (pi.applicationInfo != null) {
                compat.launcherUid = pi.applicationInfo.uid;
            }
            compat.desktop = Desktop.forVersion(compat.launcherVersionCode);
            if (compat.desktop == null) {
                compat.message = "此桌面版本暂未适配 (code=" + compat.launcherVersionCode + ")";
            }
        } catch (Exception e) {
            compat.message = "未检测到系统桌面";
        }

        List<Row> dbRows = new ArrayList<>();
        Map<String, Integer> compCounts = new HashMap<>();
        Set<String> engineDbPkgs = new HashSet<>();

        File dbFile = new File(WatchfacePaths.LAUNCHER_DB);
        File prefFile = new File(WatchfacePaths.LAUNCHER_PREF_XML);
        String compatError = null;
        if (compat.desktop != null && (!dbFile.isFile() || !prefFile.isFile())) {
            compatError = "找不到桌面核心数据文件";
        }

        boolean watch4 = compat.desktop == Desktop.WATCH_4;
        if (dbFile.isFile()) {
            String[] launcherErr = {null};
            withReadOnlyDbCopy(dbFile, db -> {
                try {
                    dbRows.addAll(readAllRows(db));
                } catch (Exception ignored) {
                }
                if (compat.desktop != null) {
                    try {
                        validateOpenDb(db, "launcher.db", "watch_face_info", REQUIRED_WF_COLS,
                            compat.desktop.launcherVersion, compat.desktop.launcherIdentity,
                            watch4 ? new String[] {"is_warning", "file_unique", "is_edit"} : new String[0]);
                    } catch (Exception e) {
                        launcherErr[0] = e.getMessage();
                    }
                }
            });
            if (compatError == null && launcherErr[0] != null) {
                compatError = "桌面数据库校验失败: " + launcherErr[0];
            }
        }

        File engFile = new File(WatchfacePaths.ENGINE_DB);
        if (engFile.isFile() && engFile.length() > 0) {
            String[] engErr = {null};
            withReadOnlyDbCopy(engFile, edb -> {
                try (Cursor c = edb.rawQuery(
                        "SELECT watchface_pkg FROM engine_watchface_info", null)) {
                    while (c.moveToNext()) {
                        engineDbPkgs.add(c.getString(0));
                    }
                } catch (Exception ignored) {
                }
                if (compat.desktop != null) {
                    try {
                        validateOpenDb(edb, "engine_watchface.db", "engine_watchface_info", REQUIRED_ENGINE_COLS,
                            2, compat.desktop.engineIdentity,
                            watch4 ? new String[] {"is_edit"} : new String[] {"pay_state"});
                    } catch (Exception e) {
                        engErr[0] = e.getMessage();
                    }
                }
            });
            if (compatError == null && engErr[0] != null) {
                compatError = "桌面数据库校验失败: " + engErr[0];
            }
        }

        File compFile = new File(WatchfacePaths.COMPLICATIONS_DB);
        if (compFile.isFile() && compFile.length() > 0) {
            String[] compErr = {null};
            withReadOnlyDbCopy(compFile, cdb -> {
                try (Cursor c = cdb.rawQuery(
                        "SELECT watch_face_component, COUNT(*) FROM complications "
                            + "GROUP BY watch_face_component", null)) {
                    while (c.moveToNext()) {
                        String comp = c.getString(0);
                        if (comp != null) {
                            compCounts.put(comp, c.getInt(1));
                        }
                    }
                } catch (Exception ignored) {
                }
                if (compat.desktop != null) {
                    try {
                        validateOpenDb(cdb, "complications.db", "complications",
                            new String[] {"watch_face_component", "initDefault"},
                            compat.desktop.complicationsVersion, compat.desktop.complicationsIdentity,
                            watch4 ? new String[] {"replace_mode", "replace_id"} : new String[0]);
                    } catch (Exception e) {
                        compErr[0] = e.getMessage();
                    }
                }
            });
            if (compatError == null && compErr[0] != null) {
                compatError = "桌面数据库校验失败: " + compErr[0];
            }
        }

        if (compat.desktop != null) {
            if (compatError == null) {
                compat.ok = true;
                compat.message = compat.desktop.name + " 校验通过";
            } else {
                compat.message = compatError;
            }
        }

        JSONObject root = new JSONObject();
        root.put("compatOk", compat.ok);
        root.put("compatMessage", compat.message);
        root.put("launcherVersionCode", compat.launcherVersionCode);
        root.put("launcherVersionName", compat.launcherVersionName);
        root.put("maxActiveSlots", compat.desktop == null ? 8 : compat.desktop.maxActiveSlots);

        Map<String, ApplicationInfo> installedApps = WatchfacePaths.mapInstalledApplications(pm);
        Map<String, WatchfacePaths.InstalledService> discovered =
            WatchfacePaths.discoverInstalledWatchfaceServices(pm);

        String activeComponent = "";
        String activeNotTry = "";
        if (prefFile.isFile()) {
            Document doc = parseXml(prefFile);
            activeComponent = readPrefString(doc, PREF_PRESENT);
            activeNotTry = readPrefString(doc, PREF_NOT_TRY);
        }
        root.put("activeComponent", activeComponent);
        root.put("activeNotTryComponent", activeNotTry);

        // Order rows: main carousel (0..7) sorted by position ASC, then -2, then -1
        Collections.sort(dbRows, (a, b) -> {
            int ga = a.position >= 0 ? 0 : (a.position == -2 ? 1 : 2);
            int gb = b.position >= 0 ? 0 : (b.position == -2 ? 1 : 2);
            if (ga != gb) {
                return Integer.compare(ga, gb);
            }
            if (ga == 0 && a.position != b.position) {
                return Integer.compare(a.position, b.position);
            }
            return Long.compare(a.id, b.id);
        });

        int carouselCount = 0;
        int moreCount = 0;
        int trashCount = 0;
        Set<String> trackedComponents = new HashSet<>();
        Set<String> trackedPkgs = new HashSet<>();
        JSONArray wfArray = new JSONArray();

        for (Row row : dbRows) {
            String key = row.componentKey();
            trackedComponents.add(key);
            trackedPkgs.add(row.packageName);
            if (row.position >= 0) {
                carouselCount++;
            } else if (row.position == -2) {
                moreCount++;
            } else {
                trashCount++;
            }

            ApplicationInfo ai = installedApps.get(row.packageName);
            WatchfacePaths.InstalledService svc = discovered.get(key);
            boolean isEngine = row.isEngine == 1;
            boolean engineDirExists = false;
            if (isEngine && WatchfacePaths.isSafePackageName(row.packageName)) {
                engineDirExists = new File(WatchfacePaths.ENGINE_WF_DIR, row.packageName).isDirectory();
            }
            boolean installed = isEngine ? (engineDirExists || engineDbPkgs.contains(row.packageName))
                : (ai != null);
            boolean systemApp = !isEngine && WatchfacePaths.isSystemApplication(ai);
            boolean hasMcu = !isEngine
                && (svc != null ? svc.hasMcuAssets : (ai != null && WatchfacePaths.apkHasMcuAssets(ai.sourceDir)));

            String displayLabel = row.label;
            if (WatchfacePaths.isEmpty(displayLabel) && svc != null) {
                displayLabel = svc.label;
            }
            if (WatchfacePaths.isEmpty(displayLabel)) {
                displayLabel = row.packageName;
            }

            JSONObject obj = new JSONObject();
            obj.put("id", row.id);
            obj.put("label", displayLabel);
            obj.put("packageName", row.packageName);
            obj.put("className", row.className);
            obj.put("component", key);
            obj.put("position", row.position);
            obj.put("styleIndex", row.styleIndex);
            obj.put("sendResourceCompleted",
                row.sendResourceCompleted == null ? 0 : row.sendResourceCompleted);
            obj.put("isEngine", isEngine);
            obj.put("payState", row.payState);
            obj.put("isActive", key.equals(activeComponent));
            obj.put("installed", installed);
            obj.put("systemApp", systemApp);
            obj.put("hasMcuAssets", hasMcu);
            obj.put("engineDirExists", engineDirExists);
            obj.put("inEngineDb", engineDbPkgs.contains(row.packageName));
            obj.put("complicationsCount", compCounts.containsKey(key) ? compCounts.get(key) : 0);
            obj.put("previewPath", row.previewPath == null ? "" : row.previewPath);
            wfArray.put(obj);
        }

        JSONArray unregArray = new JSONArray();
        for (WatchfacePaths.InstalledService svc : discovered.values()) {
            String key = WatchfacePaths.componentKey(svc.packageName, svc.className);
            if (!trackedComponents.contains(key) && !trackedPkgs.contains(svc.packageName)) {
                JSONObject u = new JSONObject();
                u.put("label", svc.label);
                u.put("packageName", svc.packageName);
                u.put("className", svc.className);
                u.put("component", key);
                u.put("systemApp", svc.isSystemApp);
                u.put("hasMcuAssets", svc.hasMcuAssets);
                u.put("previewResId", svc.previewResId);
                u.put("smallPreviewResId", svc.smallPreviewResId);
                unregArray.put(u);
            }
        }

        root.put("carouselCount", carouselCount);
        root.put("moreCount", moreCount);
        root.put("trashCount", trashCount);
        root.put("watchfaces", wfArray);
        root.put("unregistered", unregArray);
        root.put("backups", listBackups(compat.desktop));
        return root;
    }

    private static JSONArray listBackups(Desktop currentDesktop) {
        JSONArray arr = new JSONArray();
        File root = new File(WatchfacePaths.BACKUP_ROOT);
        File[] dirs = root.listFiles();
        if (dirs == null) {
            return arr;
        }
        List<File> list = new ArrayList<>();
        for (File d : dirs) {
            if (d.isDirectory() && new File(d, "manifest.json").isFile()) {
                list.add(d);
            }
        }
        Collections.sort(list, (a, b) -> b.getName().compareTo(a.getName()));
        for (File d : list) {
            try {
                String txt = WatchfacePaths.readStreamUtf8(
                    new FileInputStream(new File(d, "manifest.json")));
                JSONObject m = new JSONObject(txt);
                JSONObject item = new JSONObject();
                item.put("name", d.getName());
                item.put("timestamp", m.optString("timestamp", d.getName()));
                item.put("reason", m.optString("reason", ""));
                Desktop savedDesktop = Desktop.forVersion(m.optLong("launcherVersionCode"));
                item.put("desktop", savedDesktop == null ? "未知桌面" : savedDesktop.name);
                item.put("compatible", currentDesktop != null && savedDesktop == currentDesktop);
                item.put("fileCount", m.optJSONObject("files") == null
                    ? 0 : m.optJSONObject("files").length());
                arr.put(item);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }

    static JSONObject createManualBackup(Context ctx, String reason) throws Exception {
        return withFileLock(() -> {
            CompatReport compat = checkCompat(ctx);
            if (!compat.ok) {
                throw new IllegalStateException(compat.message);
            }
            String safeReason = sanitizeReason(reason);
            boolean hadToStop = false;
            try {
                if (hasPendingDbWrites()) {
                    stopLauncherConfirmed();
                    hadToStop = true;
                }
                String name = writeVerifiedBackup(safeReason, compat);
                JSONObject res = new JSONObject();
                res.put("backupName", name);
                res.put("message", "已创建备份: " + name);
                return res;
            } finally {
                if (hadToStop) {
                    startLauncherActivity();
                }
            }
        });
    }

    static JSONObject activateWatchface(Context ctx, String pkg, String cls) throws Exception {
        validateComponentArgs(pkg, cls);
        return executeAtomicEdit(ctx, "activate", false, true,
                (c, ldb, edb, cdb, prefDoc, compat) -> {
            Row target = findRow(ldb, pkg, cls);
            if (target == null) {
                throw new IllegalArgumentException("未在桌面数据库中找到表盘: " + pkg);
            }
            verifyTargetResolvable(c, target);

            String targetComp = target.componentKey();
            if (target.position < 0) {
                insertAtSlotZeroWithCapacity(ldb, compat.desktop.maxActiveSlots, target, targetComp);
            } else {
                repackActivePositions(ldb, compat.desktop.maxActiveSlots, targetComp);
            }
            setPrefString(prefDoc, PREF_PRESENT, targetComp);
            setPrefString(prefDoc, PREF_NOT_TRY, targetComp);
            return "已切换当前表盘为「" + safeLabel(target) + "」，正在应用到桌面";
        });
    }

    static JSONObject moveToMore(Context ctx, String pkg, String cls) throws Exception {
        validateComponentArgs(pkg, cls);
        return executeAtomicEdit(ctx, "move-more", false, false,
                (c, ldb, edb, cdb, prefDoc, compat) -> {
            Row target = findRow(ldb, pkg, cls);
            if (target == null) {
                throw new IllegalArgumentException("未找到表盘记录: " + pkg);
            }
            List<Row> activeList = readActiveRows(ldb);
            if (target.position >= 0 && activeList.size() <= 1) {
                throw new IllegalStateException("主表盘至少需要保留 1 个可用表盘，不能全部移入更多");
            }
            String currentActive = readPrefString(prefDoc, PREF_PRESENT);
            String targetComp = target.componentKey();
            if (targetComp.equals(currentActive)) {
                Row fallback = pickFallbackRow(activeList, readMoreRows(ldb), targetComp, c);
                if (fallback == null) {
                    throw new IllegalStateException("没有可切换的备用表盘");
                }
                if (fallback.position < 0) {
                    updatePosition(ldb, fallback.id, compat.desktop.maxActiveSlots, 0L);
                }
                String fbComp = fallback.componentKey();
                setPrefString(prefDoc, PREF_PRESENT, fbComp);
                setPrefString(prefDoc, PREF_NOT_TRY, fbComp);
                currentActive = fbComp;
            }
            updatePosition(ldb, target.id, -2, System.currentTimeMillis());
            repackActivePositions(ldb, compat.desktop.maxActiveSlots, currentActive);
            return "已将「" + safeLabel(target) + "」移入更多（保留不卸载）";
        });
    }

    static JSONObject restoreToMain(Context ctx, String pkg, String cls) throws Exception {
        validateComponentArgs(pkg, cls);
        return executeAtomicEdit(ctx, "restore-main", false, false,
                (c, ldb, edb, cdb, prefDoc, compat) -> {
            Row target = findRow(ldb, pkg, cls);
            if (target == null) {
                throw new IllegalArgumentException("未找到表盘记录: " + pkg);
            }
            verifyTargetResolvable(c, target);
            String activeComp = readPrefString(prefDoc, PREF_PRESENT);
            if (target.position >= 0) {
                repackActivePositions(ldb, compat.desktop.maxActiveSlots, activeComp);
                return "「" + safeLabel(target) + "」已在主表盘轮播中";
            }
            List<Row> currentMain = readActiveRows(ldb);
            int nextPos = currentMain.size();
            updatePosition(ldb, target.id, nextPos, 0L);
            repackActivePositions(ldb, compat.desktop.maxActiveSlots, target.componentKey(), activeComp);
            return "已将「" + safeLabel(target) + "」放回主表盘轮播";
        });
    }

    static JSONObject moveSlot(Context ctx, String pkg, String cls, int delta) throws Exception {
        validateComponentArgs(pkg, cls);
        if (delta == 0) {
            throw new IllegalArgumentException("delta 不能为 0");
        }
        return executeAtomicEdit(ctx, "reorder", false, false,
                (c, ldb, edb, cdb, prefDoc, compat) -> {
            String activeComp = readPrefString(prefDoc, PREF_PRESENT);
            repackActivePositions(ldb, compat.desktop.maxActiveSlots, activeComp);
            List<Row> main = readActiveRows(ldb);
            int idx = -1;
            for (int i = 0; i < main.size(); i++) {
                Row r = main.get(i);
                if (pkg.equals(r.packageName) && cls.equals(r.className)) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                throw new IllegalStateException("该表盘不在主轮播区，请先放回主轮播");
            }
            int swapIdx = idx + (delta < 0 ? -1 : 1);
            if (swapIdx < 0 || swapIdx >= main.size()) {
                return "已在端点位置，无需移动";
            }
            Collections.swap(main, idx, swapIdx);
            for (int i = 0; i < main.size(); i++) {
                updatePosition(ldb, main.get(i).id, i, main.get(i).lastDeleteTime);
            }
            return "已调整「" + safeLabel(main.get(swapIdx)) + "」顺序";
        });
    }

    static JSONObject registerInstalledWatchface(
            Context ctx, String pkg, String cls, boolean activateNow, boolean resetMcuOnUpgrade)
            throws Exception {
        validateComponentArgs(pkg, cls);
        Map<String, WatchfacePaths.InstalledService> discovered =
            WatchfacePaths.discoverInstalledWatchfaceServices(ctx.getPackageManager());
        WatchfacePaths.InstalledService svc =
            discovered.get(WatchfacePaths.componentKey(pkg, cls));
        if (svc == null) {
            throw new IllegalArgumentException(
                "未在系统中找到声明 WATCH_FACE_SERVICE 的服务: " + pkg + "/" + cls);
        }

        return executeAtomicEdit(ctx, "register", true, activateNow,
                (c, ldb, edb, cdb, prefDoc, compat) -> {
            Row existing = findRow(ldb, pkg, cls);
            String targetComp = WatchfacePaths.componentKey(pkg, cls);
            String activeComp = readPrefString(prefDoc, PREF_PRESENT);

            if (existing != null) {
                ContentValues cv = new ContentValues();
                cv.put("label", svc.label);
                cv.put("preview_res_id", svc.previewResId);
                cv.put("small_preview_res_id", svc.smallPreviewResId);
                cv.put("pay_state", 2);
                cv.put("last_delete_time", 0L);
                if (resetMcuOnUpgrade && svc.hasMcuAssets) {
                    cv.put("send_resource_completed", 0);
                }
                if (existing.position < 0) {
                    cv.put("position", activateNow ? -100 : compat.desktop.maxActiveSlots);
                }
                ldb.update("watch_face_info", cv, "_id=?",
                    new String[] {String.valueOf(existing.id)});
                if (activateNow && existing.position < 0) {
                    Row updated = findRow(ldb, pkg, cls);
                    insertAtSlotZeroWithCapacity(ldb, compat.desktop.maxActiveSlots, updated, targetComp);
                } else {
                    repackActivePositions(ldb, compat.desktop.maxActiveSlots, targetComp, activeComp);
                }
            } else {
                ContentValues cv = new ContentValues();
                cv.put("label", svc.label);
                cv.put("package_name", svc.packageName);
                cv.put("class_name", svc.className);
                cv.put("preview_res_id", svc.previewResId);
                cv.put("small_preview_res_id", svc.smallPreviewResId);
                cv.put("position", activateNow ? -1 : compat.desktop.maxActiveSlots);
                cv.put("style_index", 0);
                cv.put("last_delete_time", 0L);
                cv.put("wf_type", 0);
                cv.put("preview_path", "");
                cv.put("preview_path_small", "");
                cv.put("send_resource_completed", svc.hasMcuAssets ? 0 : 1);
                cv.put("is_engine", 0);
                cv.put("pay_state", 2);
                long newId = insertWatchface(ldb, cv, compat.desktop);
                Row inserted = findRowById(ldb, newId);
                if (activateNow) {
                    insertAtSlotZeroWithCapacity(ldb, compat.desktop.maxActiveSlots, inserted, targetComp);
                } else {
                    repackActivePositions(ldb, compat.desktop.maxActiveSlots, targetComp, activeComp);
                }
            }

            if (activateNow) {
                setPrefString(prefDoc, PREF_PRESENT, targetComp);
                setPrefString(prefDoc, PREF_NOT_TRY, targetComp);
                return "已加载并激活表盘「" + svc.label + "」";
            }
            return "已加载表盘「" + svc.label + "」到主轮播";
        });
    }

    private static long insertWatchface(SQLiteDatabase db, ContentValues values, Desktop desktop) {
        if (desktop == Desktop.WATCH_4) {
            values.put("is_warning", 0);
            values.put("file_unique", "");
            values.put("is_edit", 0);
        }
        return db.insertOrThrow("watch_face_info", null, values);
    }

    private static void upsertEngine(SQLiteDatabase db, ContentValues values, Desktop desktop) {
        if (desktop == Desktop.WATCH_3) {
            values.put("pay_state", 0);
        }
        if (db.update("engine_watchface_info", values, "watchface_pkg=?",
                new String[] {values.getAsString("watchface_pkg")}) == 0) {
            if (desktop == Desktop.WATCH_4) {
                values.put("is_edit", 0);
            }
            db.insertOrThrow("engine_watchface_info", null, values);
        }
    }

    static JSONObject installApkFile(Context ctx, String apkPath, boolean activateNow)
            throws Exception {
        if (WatchfacePaths.isEmpty(apkPath)) {
            throw new IllegalArgumentException("APK 路径为空");
        }
        File apkFile = new File(apkPath);
        if (!apkFile.isFile()) {
            throw new IllegalArgumentException("找不到 APK 文件: " + apkPath);
        }
        JSONObject meta = WatchfacePaths.inspectArchiveApk(ctx.getPackageManager(), apkFile);
        String pkg = meta.optString("packageName", "");
        if (!WatchfacePaths.isSafePackageName(pkg) || meta.optBoolean("forbiddenPkg", false)) {
            throw new IllegalArgumentException("不允许通过本工具安装或覆盖该包名: " + pkg);
        }
        CompatReport compat = checkCompat(ctx);
        if (!compat.ok) {
            throw new IllegalStateException(compat.message);
        }
        long apkSize = apkFile.length();
        if (apkSize <= 0L) {
            throw new IllegalArgumentException("APK 文件为空: " + apkPath);
        }
        // Stream via anonymous pipe instead of passing the /sdcard path directly so system_server
        // never opens a fuse:file path or raw FD under SELinux Enforcing.
        WatchfacePaths.CmdResult res = WatchfacePaths.runCommandWithInput(
            apkFile,
            80,
            "/system/bin/cmd", "package", "install", "-r", "-d", "--user", "0",
            "-S", Long.toString(apkSize));
        String combined = (res.stdout + "\n" + res.stderr).trim();
        if (res.exitCode != 0 || !combined.contains("Success")) {
            throw new IllegalStateException("安装 APK 失败: " + combined);
        }

        // Re-query PackageManager after install to get the canonical WATCH_FACE_SERVICE class
        Map<String, WatchfacePaths.InstalledService> discovered =
            WatchfacePaths.discoverInstalledWatchfaceServices(ctx.getPackageManager());
        WatchfacePaths.InstalledService matched = null;
        for (WatchfacePaths.InstalledService svc : discovered.values()) {
            if (pkg.equals(svc.packageName)) {
                matched = svc;
                break;
            }
        }
        if (matched == null) {
            throw new IllegalStateException(
                "APK 已安装 (" + pkg + ")，但未声明 WATCH_FACE_SERVICE + WATCH_FACE，已跳过写入桌面数据库");
        }
        return registerInstalledWatchface(ctx, matched.packageName, matched.className,
            activateNow, true);
    }

    static JSONObject installEngineZip(Context ctx, String zipPath, boolean activateNow)
            throws Exception {
        if (WatchfacePaths.isEmpty(zipPath)) {
            throw new IllegalArgumentException("ZIP 路径为空");
        }
        File zipFile = new File(zipPath);
        if (!zipFile.isFile()) {
            throw new IllegalArgumentException("找不到引擎表盘 ZIP: " + zipPath);
        }
        WatchfacePaths.EngineZipMeta meta = WatchfacePaths.parseEngineZip(zipFile);
        File stageDir = new File(WatchfacePaths.WFM_ROOT, "stage_" + System.currentTimeMillis());
        try {
            WatchfacePaths.safeExtractZip(zipFile, stageDir);
            File previewFile = new File(stageDir, meta.previewEntry);
            if (!previewFile.isFile()) {
                throw new IllegalStateException("解压后缺少预览图: " + meta.previewEntry);
            }

            return executeAtomicEdit(ctx, "install-zip", true, activateNow,
                    (c, ldb, edb, cdb, prefDoc, compat) -> {
                File engineBase = new File(WatchfacePaths.ENGINE_WF_DIR);
                if (!engineBase.isDirectory() && !engineBase.mkdirs()) {
                    throw new IOException("无法创建引擎表盘目录: " + engineBase);
                }
                File destDir = WatchfacePaths.resolveChildSafe(engineBase, meta.packageName);
                WatchfacePaths.deleteRecursivelySafe(engineBase, destDir);
                WatchfacePaths.copyDirContents(stageDir, destDir);
                applyEngineTreePermissions(engineBase, destDir, compat.launcherUid);

                File stageVideos = new File(stageDir, "videos");
                if (stageVideos.isDirectory()) {
                    File sdBase = new File(WatchfacePaths.SD_WATCHFACE_DIR);
                    if (!sdBase.exists()) {
                        sdBase.mkdirs();
                    }
                    File sdTarget = WatchfacePaths.resolveChildSafe(sdBase, meta.packageName);
                    WatchfacePaths.deleteRecursivelySafe(sdBase, sdTarget);
                    WatchfacePaths.copyDirContents(stageVideos, sdTarget);
                }

                String previewAbs = new File(destDir, meta.previewEntry).getAbsolutePath();
                String smallAbs = meta.previewSmallEntry == null
                    ? null : new File(destDir, meta.previewSmallEntry).getAbsolutePath();
                long now = System.currentTimeMillis();

                if (edb != null) {
                    ContentValues ecv = new ContentValues();
                    ecv.put("watchface_pkg", meta.packageName);
                    ecv.put("engine_pkg", WatchfacePaths.UI_ENGINE_PKG);
                    ecv.put("label", meta.label);
                    ecv.put("label_zh_cn", meta.labelZhCn);
                    ecv.put("label_zh_hk",
                        WatchfacePaths.isEmpty(meta.labelZhHk) ? meta.labelZhCn : meta.labelZhHk);
                    ecv.put("label_zh_tw",
                        WatchfacePaths.isEmpty(meta.labelZhTw) ? meta.labelZhCn : meta.labelZhTw);
                    ecv.put("preview_path", previewAbs);
                    if (smallAbs != null) {
                        ecv.put("preview_path_small", smallAbs);
                    } else {
                        ecv.putNull("preview_path_small");
                    }
                    ecv.put("version_code", meta.versionCode);
                    ecv.put("version_name", meta.versionName);
                    ecv.put("install_time", now);
                    ecv.put("update_time", now);
                    upsertEngine(edb, ecv, compat.desktop);
                }

                String cls = WatchfacePaths.UI_ENGINE_PKG;
                String targetComp = WatchfacePaths.componentKey(meta.packageName, cls);
                String activeComp = readPrefString(prefDoc, PREF_PRESENT);
                Row existing = findRow(ldb, meta.packageName, cls);
                ContentValues cv = new ContentValues();
                cv.put("label", meta.labelZhCn);
                cv.put("package_name", meta.packageName);
                cv.put("class_name", cls);
                cv.put("preview_res_id", 0);
                cv.put("small_preview_res_id", 0);
                cv.put("style_index", 0);
                cv.put("last_delete_time", now);
                cv.put("wf_type", 0);
                cv.put("preview_path", previewAbs);
                if (smallAbs != null) {
                    cv.put("preview_path_small", smallAbs);
                } else {
                    cv.putNull("preview_path_small");
                }
                cv.put("send_resource_completed", 1);
                cv.put("is_engine", 1);
                cv.put("pay_state", 2);

                if (existing != null) {
                    ldb.update("watch_face_info", cv, "_id=?",
                        new String[] {String.valueOf(existing.id)});
                    if (activateNow && existing.position < 0) {
                        Row updated = findRow(ldb, meta.packageName, cls);
                        insertAtSlotZeroWithCapacity(ldb, compat.desktop.maxActiveSlots, updated, targetComp);
                    } else if (!activateNow && existing.position < 0) {
                        updatePosition(ldb, existing.id, compat.desktop.maxActiveSlots, now);
                        repackActivePositions(ldb, compat.desktop.maxActiveSlots, targetComp, activeComp);
                    } else {
                        repackActivePositions(ldb, compat.desktop.maxActiveSlots, targetComp, activeComp);
                    }
                } else {
                    cv.put("position", compat.desktop.maxActiveSlots);
                    long newId = insertWatchface(ldb, cv, compat.desktop);
                    Row inserted = findRowById(ldb, newId);
                    if (activateNow) {
                        insertAtSlotZeroWithCapacity(ldb, compat.desktop.maxActiveSlots, inserted, targetComp);
                    } else {
                        repackActivePositions(ldb, compat.desktop.maxActiveSlots, targetComp, activeComp);
                    }
                }

                if (activateNow) {
                    setPrefString(prefDoc, PREF_PRESENT, targetComp);
                    setPrefString(prefDoc, PREF_NOT_TRY, targetComp);
                    return "已安装并激活引擎表盘「" + meta.labelZhCn + "」";
                }
                return "已安装引擎表盘「" + meta.labelZhCn + "」到主轮播";
            });
        } finally {
            WatchfacePaths.deleteRecursivelySafe(new File(WatchfacePaths.WFM_ROOT), stageDir);
        }
    }

    static JSONObject uninstallWatchface(Context ctx, String pkg, String cls) throws Exception {
        validateComponentArgs(pkg, cls);
        if (WatchfacePaths.LAUNCHER_PKG.equals(pkg)
                || WatchfacePaths.SELF_PKG.equals(pkg)
                || "android".equals(pkg)) {
            throw new SecurityException("禁止卸载核心系统或管理应用: " + pkg);
        }
        final boolean[] shouldPmUninstall = {false};
        JSONObject result = executeAtomicEdit(ctx, "uninstall", true, false,
                (c, ldb, edb, cdb, prefDoc, compat) -> {
            Row target = findRow(ldb, pkg, cls);
            if (target == null) {
                throw new IllegalArgumentException("桌面数据库中不存在该表盘: " + pkg);
            }
            boolean isEngine = target.isEngine == 1;
            ApplicationInfo ai = null;
            try {
                ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            } catch (PackageManager.NameNotFoundException ignored) {
            }
            if (!isEngine && ai != null && WatchfacePaths.isSystemApplication(ai)) {
                throw new SecurityException(
                    "系统内置表盘不可卸载，请改用「移入更多」隐藏");
            }

            List<Row> activeRows = readActiveRows(ldb);
            List<Row> moreRows = readMoreRows(ldb);
            String targetComp = target.componentKey();
            String activeComp = readPrefString(prefDoc, PREF_PRESENT);

            Row fallback = pickFallbackRow(activeRows, moreRows, targetComp, c);
            if (target.position >= 0 && activeRows.size() <= 1 && fallback == null) {
                throw new IllegalStateException("找不到任何可替代的可用表盘，已取消删除");
            }
            if (targetComp.equals(activeComp)) {
                if (fallback == null) {
                    throw new IllegalStateException("无替代激活表盘，已取消删除");
                }
                if (fallback.position < 0) {
                    updatePosition(ldb, fallback.id, compat.desktop.maxActiveSlots, 0L);
                }
                String fbComp = fallback.componentKey();
                setPrefString(prefDoc, PREF_PRESENT, fbComp);
                setPrefString(prefDoc, PREF_NOT_TRY, fbComp);
                activeComp = fbComp;
            } else if (target.position >= 0 && activeRows.size() <= 1 && fallback != null) {
                updatePosition(ldb, fallback.id, 0, 0L);
            }

            ldb.delete("watch_face_info", "_id=?", new String[] {String.valueOf(target.id)});
            repackActivePositions(ldb, compat.desktop.maxActiveSlots, activeComp);
            removePrefKey(prefDoc, targetComp);

            if (cdb != null && tableExists(cdb, "complications")) {
                cdb.delete("complications", "watch_face_component=?",
                    new String[] {targetComp});
            }

            if (isEngine) {
                if (edb != null && tableExists(edb, "engine_watchface_info")) {
                    edb.delete("engine_watchface_info", "watchface_pkg=?", new String[] {pkg});
                }
                File engineBase = new File(WatchfacePaths.ENGINE_WF_DIR);
                File engineDir = WatchfacePaths.resolveChildSafe(engineBase, pkg);
                WatchfacePaths.deleteRecursivelySafe(engineBase, engineDir);
            }

            File sdBase = new File(WatchfacePaths.SD_WATCHFACE_DIR);
            if (sdBase.isDirectory()) {
                File sdDir = WatchfacePaths.resolveChildSafe(sdBase, pkg);
                WatchfacePaths.deleteRecursivelySafe(sdBase, sdDir);
            }

            if (!isEngine && ai != null) {
                int remainingSamePkg = countRowsByPackage(ldb, pkg);
                shouldPmUninstall[0] = (remainingSamePkg == 0);
            }
            return "已清理「" + safeLabel(target) + "」配置与资源"
                + (shouldPmUninstall[0] ? "，并卸载 APK" : "");
        }, () -> {
            if (shouldPmUninstall[0]) {
                WatchfacePaths.CmdResult res =
                    WatchfacePaths.runCommand("/system/bin/pm", "uninstall", pkg);
                String out = (res.stdout + "\n" + res.stderr).trim();
                if (res.exitCode != 0 && !out.contains("Unknown package")) {
                    throw new IllegalStateException("数据库已清理，但 pm uninstall 失败: " + out);
                }
            }
        });
        return result;
    }

    static JSONObject restoreBackup(Context ctx, String backupName) throws Exception {
        if (!WatchfacePaths.isSafeBackupName(backupName)) {
            throw new IllegalArgumentException("非法备份名称: " + backupName);
        }
        return withFileLock(() -> {
            CompatReport compat = checkCompat(ctx);
            if (compat.desktop == null) {
                throw new IllegalStateException(compat.message);
            }
            File root = new File(WatchfacePaths.BACKUP_ROOT);
            File dir = WatchfacePaths.resolveChildSafe(root, backupName);
            File manifestFile = new File(dir, "manifest.json");
            if (!dir.isDirectory() || !manifestFile.isFile()) {
                throw new IllegalArgumentException("备份不存在或缺少 manifest.json: " + backupName);
            }
            JSONObject manifest = new JSONObject(
                WatchfacePaths.readStreamUtf8(new FileInputStream(manifestFile)));
            if (Desktop.forVersion(manifest.optLong("launcherVersionCode")) != compat.desktop) {
                throw new IllegalStateException("备份与当前桌面版本不兼容");
            }
            JSONObject filesObj = manifest.getJSONObject("files");
            verifyBackupIntegrity(dir, filesObj);
            validateDatabases(dir, compat.desktop);

            // Safety backup of current state before overwriting
            File ldbBackup = new File(dir, "launcher.db");
            stopLauncherConfirmed();
            String safetyPre;
            File tmpRollback = null;
            try {
                safetyPre = writeVerifiedBackup("pre-restore", compat);
                tmpRollback = snapshotLiveFiles();
                deleteSidecarFiles(WatchfacePaths.LAUNCHER_DB);
                deleteSidecarFiles(WatchfacePaths.ENGINE_DB);
                deleteSidecarFiles(WatchfacePaths.COMPLICATIONS_DB);

                WatchfacePaths.copyFile(ldbBackup, new File(WatchfacePaths.LAUNCHER_DB));
                WatchfacePaths.copyFile(new File(dir, "launcher_preference.xml"),
                    new File(WatchfacePaths.LAUNCHER_PREF_XML));
                if (filesObj.has("engine_watchface.db")) {
                    WatchfacePaths.copyFile(new File(dir, "engine_watchface.db"),
                        new File(WatchfacePaths.ENGINE_DB));
                }
                if (filesObj.has("complications.db")) {
                    WatchfacePaths.copyFile(new File(dir, "complications.db"),
                        new File(WatchfacePaths.COMPLICATIONS_DB));
                }

                fixLauncherFilePermissions(compat.launcherUid);
            } catch (Exception e) {
                if (tmpRollback != null) {
                    restoreLiveSnapshot(tmpRollback, compat.launcherUid);
                }
                throw e;
            } finally {
                deleteDirectoryQuietly(tmpRollback);
                restartLauncher(true);
            }
            JSONObject res = new JSONObject();
            res.put("message", "已回退备份 " + backupName + "（回退前自动保存: " + safetyPre + "）");
            return res;
        });
    }

    private interface PreStartHook {
        void run() throws Exception;
    }

    private interface LockTask<T> {
        T run() throws Exception;
    }

    private static JSONObject executeAtomicEdit(
            Context ctx,
            String backupReason,
            boolean forceBackup,
            boolean launchHomeAfter,
            LauncherTransaction tx) throws Exception {
        return executeAtomicEdit(ctx, backupReason, forceBackup, launchHomeAfter, tx, null);
    }

    private static JSONObject executeAtomicEdit(
            Context ctx,
            String backupReason,
            boolean forceBackup,
            boolean launchHomeAfter,
            LauncherTransaction tx,
            PreStartHook preStartHook) throws Exception {
        return withFileLock(() -> {
            CompatReport compat = checkCompat(ctx);
            if (!compat.ok) {
                throw new IllegalStateException(compat.message);
            }

            stopLauncherConfirmed();
            File preSnapshot = null;
            String msg;
            try {
                if (forceBackup || !hasAnyBackupToday(compat.desktop)) {
                    writeVerifiedBackup(backupReason, compat);
                }
                preSnapshot = snapshotLiveFiles();
                deleteSidecarFilesIfEmpty(WatchfacePaths.LAUNCHER_DB);
                deleteSidecarFilesIfEmpty(WatchfacePaths.ENGINE_DB);
                deleteSidecarFilesIfEmpty(WatchfacePaths.COMPLICATIONS_DB);

                Document prefDoc = parseXml(new File(WatchfacePaths.LAUNCHER_PREF_XML));
                SQLiteDatabase ldb = null;
                SQLiteDatabase edb = null;
                SQLiteDatabase cdb = null;
                try {
                    ldb = openRwNoWal(WatchfacePaths.LAUNCHER_DB);
                    File engFile = new File(WatchfacePaths.ENGINE_DB);
                    if (engFile.isFile() && engFile.length() > 0) {
                        edb = openRwNoWal(WatchfacePaths.ENGINE_DB);
                    }
                    File compFile = new File(WatchfacePaths.COMPLICATIONS_DB);
                    if (compFile.isFile() && compFile.length() > 0) {
                        cdb = openRwNoWal(WatchfacePaths.COMPLICATIONS_DB);
                    }

                    ldb.beginTransaction();
                    if (edb != null) {
                        edb.beginTransaction();
                    }
                    if (cdb != null) {
                        cdb.beginTransaction();
                    }

                    msg = tx.run(ctx, ldb, edb, cdb, prefDoc, compat);
                    assertIntegrity(ldb, "launcher.db");
                    if (edb != null) {
                        assertIntegrity(edb, "engine_watchface.db");
                    }
                    if (cdb != null) {
                        assertIntegrity(cdb, "complications.db");
                    }

                    ldb.setTransactionSuccessful();
                    if (edb != null) {
                        edb.setTransactionSuccessful();
                    }
                    if (cdb != null) {
                        cdb.setTransactionSuccessful();
                    }
                } finally {
                    endTxAndClose(cdb);
                    endTxAndClose(edb);
                    endTxAndClose(ldb);
                }

                writeXmlAtomic(prefDoc, new File(WatchfacePaths.LAUNCHER_PREF_XML));
                deleteSidecarFiles(WatchfacePaths.LAUNCHER_DB);
                deleteSidecarFiles(WatchfacePaths.ENGINE_DB);
                deleteSidecarFiles(WatchfacePaths.COMPLICATIONS_DB);
                fixLauncherFilePermissions(compat.launcherUid);

                if (preStartHook != null) {
                    preStartHook.run();
                }
            } catch (Exception e) {
                if (preSnapshot != null) {
                    restoreLiveSnapshot(preSnapshot, compat.launcherUid);
                }
                restartLauncher(false);
                throw e;
            } finally {
                deleteDirectoryQuietly(preSnapshot);
            }

            restartLauncher(launchHomeAfter);
            JSONObject out = new JSONObject();
            out.put("message", msg);
            return out;
        });
    }

    private static <T> T withFileLock(LockTask<T> task) throws Exception {
        ensureRootDirs();
        try (RandomAccessFile raf = new RandomAccessFile(WatchfacePaths.LOCK_FILE, "rw");
             FileChannel ch = raf.getChannel();
             FileLock ignored = ch.lock()) {
            return task.run();
        }
    }

    private static void ensureRootDirs() throws IOException {
        File root = new File(WatchfacePaths.WFM_ROOT);
        File backups = new File(WatchfacePaths.BACKUP_ROOT);
        File tmp = new File(WatchfacePaths.WFM_ROOT, "tmp");
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new IOException("无法创建目录: " + root);
        }
        if (!backups.isDirectory() && !backups.mkdirs()) {
            throw new IOException("无法创建备份目录: " + backups);
        }
        if (!tmp.isDirectory() && !tmp.mkdirs()) {
            throw new IOException("无法创建临时目录: " + tmp);
        }
        try {
            Os.chmod(root.getAbsolutePath(), 0700);
            Os.chmod(backups.getAbsolutePath(), 0700);
            Os.chmod(tmp.getAbsolutePath(), 0700);
        } catch (Exception ignored) {
        }
    }

    private static void stopLauncherConfirmed() throws Exception {
        WatchfacePaths.runCommand("/system/bin/am", "force-stop", WatchfacePaths.LAUNCHER_PKG);
        long deadline = System.currentTimeMillis() + 2500L;
        while (System.currentTimeMillis() < deadline) {
            WatchfacePaths.CmdResult pidRes =
                WatchfacePaths.runCommand("/system/bin/pidof", WatchfacePaths.LAUNCHER_PKG);
            if (pidRes.exitCode != 0 || pidRes.stdout.trim().isEmpty()) {
                Thread.sleep(100L);
                return;
            }
            Thread.sleep(100L);
            WatchfacePaths.runCommand("/system/bin/am", "force-stop", WatchfacePaths.LAUNCHER_PKG);
        }
        throw new IllegalStateException("桌面进程未停止，请稍后重试");
    }

    private static void startLauncherActivity() throws Exception {
        WatchfacePaths.runCommand("/system/bin/am", "start", "-n", WatchfacePaths.LAUNCHER_ACTIVITY);
    }

    private static void restartLauncher(boolean launchHomeAfter) {
        try {
            startLauncherActivity();
            if (!launchHomeAfter) {
                // Allow Launcher onCreate to pick up DB changes cleanly, then return to manager UI
                Thread.sleep(650L);
                WatchfacePaths.runCommand("/system/bin/am", "start",
                    "-n", WatchfacePaths.SELF_PKG + "/io.github.nextoppowatch.app.MainActivity",
                    "--es", "page", "watchfaces",
                    "--activity-single-top");
            }
        } catch (Exception ignored) {
        }
    }

    private static SQLiteDatabase openRwNoWal(String path) {
        SQLiteDatabase db = SQLiteDatabase.openDatabase(
            path, null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        try {
            db.disableWriteAheadLogging();
        } catch (Exception ignored) {
        }
        return db;
    }

    private static void endTxAndClose(SQLiteDatabase db) {
        if (db == null) {
            return;
        }
        try {
            if (db.inTransaction()) {
                db.endTransaction();
            }
        } catch (Exception ignored) {
        }
        try {
            db.close();
        } catch (Exception ignored) {
        }
    }

    private static void deleteSidecarFiles(String dbPath) {
        String[] suffixes = {"-wal", "-shm", "-journal"};
        for (String s : suffixes) {
            File f = new File(dbPath + s);
            if (f.exists()) {
                f.delete();
            }
        }
    }

    private static void deleteSidecarFilesIfEmpty(String dbPath) {
        String[] suffixes = {"-wal", "-shm", "-journal"};
        for (String s : suffixes) {
            File f = new File(dbPath + s);
            if (f.exists() && f.length() == 0L) {
                f.delete();
            }
        }
    }

    private static void fixLauncherFilePermissions(int launcherUid) throws Exception {
        String[] targets = {
            WatchfacePaths.LAUNCHER_DB,
            WatchfacePaths.ENGINE_DB,
            WatchfacePaths.COMPLICATIONS_DB,
            WatchfacePaths.LAUNCHER_PREF_XML,
        };
        for (String p : targets) {
            File f = new File(p);
            if (!f.exists()) {
                continue;
            }
            Os.chown(p, launcherUid, launcherUid);
            Os.chmod(p, 0660);
            applySelinuxContext(p, false);
        }
    }

    private static void applyEngineTreePermissions(
            File boundaryDir, File targetDir, int launcherUid) throws Exception {
        String rootCanon = boundaryDir.getCanonicalPath();
        String targetCanon = targetDir.getCanonicalPath();
        if (!targetCanon.startsWith(rootCanon + File.separator)) {
            throw new SecurityException("非法权限修复路径: " + targetCanon);
        }
        chownChmodRecursive(targetDir, launcherUid);
        applySelinuxContext(targetCanon, true);
    }

    private static void chownChmodRecursive(File f, int uid) throws Exception {
        Os.chown(f.getAbsolutePath(), uid, uid);
        if (f.isDirectory()) {
            Os.chmod(f.getAbsolutePath(), 0700);
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    chownChmodRecursive(c, uid);
                }
            }
        } else {
            Os.chmod(f.getAbsolutePath(), 0600);
        }
    }

    private static void applySelinuxContext(String path, boolean recursive)
            throws IOException, InterruptedException {
        WatchfacePaths.CmdResult res = recursive
            ? WatchfacePaths.runCommand(
                "/system/bin/chcon", "-R", WatchfacePaths.SELINUX_SYSTEM_APP_DATA, path)
            : WatchfacePaths.runCommand(
                "/system/bin/chcon", WatchfacePaths.SELINUX_SYSTEM_APP_DATA, path);
        if (res.exitCode != 0) {
            throw new IOException("chcon 失败 (" + path + "): " + res.stderr);
        }
    }

    private static String writeVerifiedBackup(String reason, CompatReport compat) throws Exception {
        requireSettledDbFiles();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String dirName = stamp + "-" + sanitizeReason(reason);
        File root = new File(WatchfacePaths.BACKUP_ROOT);
        File dir = WatchfacePaths.resolveChildSafe(root, dirName);
        int suffix = 1;
        while (dir.exists()) {
            dir = WatchfacePaths.resolveChildSafe(root, dirName + "-" + suffix);
            suffix++;
        }
        if (!dir.mkdirs()) {
            throw new IOException("无法创建备份目录: " + dir);
        }
        Os.chmod(dir.getAbsolutePath(), 0700);

        String[] sources = {
            WatchfacePaths.LAUNCHER_DB,
            WatchfacePaths.LAUNCHER_PREF_XML,
            WatchfacePaths.ENGINE_DB,
            WatchfacePaths.COMPLICATIONS_DB,
        };
        JSONObject filesObj = new JSONObject();
        for (String srcPath : sources) {
            File src = new File(srcPath);
            if (!src.isFile() || src.length() == 0L) {
                if (srcPath.equals(WatchfacePaths.LAUNCHER_DB)
                        || srcPath.equals(WatchfacePaths.LAUNCHER_PREF_XML)) {
                    throw new IllegalStateException("关键文件缺失或为空: " + srcPath);
                }
                continue;
            }
            File dst = WatchfacePaths.resolveChildSafe(dir, src.getName());
            WatchfacePaths.copyFile(src, dst);
            Os.chmod(dst.getAbsolutePath(), 0600);
            if (src.getName().endsWith(".db")) {
                try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
                        dst.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                    assertIntegrity(db, "backup/" + src.getName());
                }
            }
            JSONObject meta = new JSONObject();
            meta.put("size", dst.length());
            meta.put("sha256", WatchfacePaths.sha256Hex(dst));
            filesObj.put(src.getName(), meta);
        }

        JSONObject manifest = new JSONObject();
        manifest.put("timestamp", stamp);
        manifest.put("reason", reason);
        manifest.put("launcherVersionCode", compat.launcherVersionCode);
        manifest.put("files", filesObj);
        try (FileOutputStream fos = new FileOutputStream(new File(dir, "manifest.json"))) {
            fos.write((manifest.toString(2) + "\n").getBytes("UTF-8"));
        }
        pruneOldBackups();
        return dir.getName();
    }

    private static void verifyBackupIntegrity(File dir, JSONObject filesObj) throws Exception {
        if (!filesObj.has("launcher.db") || !filesObj.has("launcher_preference.xml")) {
            throw new IllegalStateException("备份不完整，缺少 launcher.db 或 launcher_preference.xml");
        }
        JSONArray names = filesObj.names();
        if (names == null) {
            throw new IllegalStateException("备份文件清单为空");
        }
        for (int i = 0; i < names.length(); i++) {
            String fname = names.getString(i);
            File f = WatchfacePaths.resolveChildSafe(dir, fname);
            if (!f.isFile()) {
                throw new IllegalStateException("备份文件缺失: " + fname);
            }
            JSONObject expect = filesObj.getJSONObject(fname);
            String actualHash = WatchfacePaths.sha256Hex(f);
            if (!expect.getString("sha256").equalsIgnoreCase(actualHash)) {
                throw new IllegalStateException("备份校验失败 (SHA256 不匹配): " + fname);
            }
        }
    }

    private static boolean hasAnyBackupToday(Desktop desktop) {
        String today = new SimpleDateFormat("yyyyMMdd-", Locale.US).format(new Date());
        File root = new File(WatchfacePaths.BACKUP_ROOT);
        File[] list = root.listFiles();
        if (list == null) {
            return false;
        }
        for (File d : list) {
            if (d.isDirectory() && d.getName().startsWith(today)
                    && new File(d, "manifest.json").isFile()) {
                try {
                    JSONObject manifest = new JSONObject(WatchfacePaths.readStreamUtf8(
                        new FileInputStream(new File(d, "manifest.json"))));
                    if (Desktop.forVersion(manifest.optLong("launcherVersionCode")) == desktop) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return false;
    }

    private static void pruneOldBackups() throws IOException {
        File root = new File(WatchfacePaths.BACKUP_ROOT);
        File[] list = root.listFiles();
        if (list == null || list.length <= MAX_BACKUPS) {
            return;
        }
        Arrays.sort(list, (a, b) -> b.getName().compareTo(a.getName()));
        for (int i = MAX_BACKUPS; i < list.length; i++) {
            if (list[i].isDirectory()) {
                WatchfacePaths.deleteRecursivelySafe(root, list[i]);
            }
        }
    }

    private static boolean hasPendingDbWrites() {
        for (String path : new String[] {WatchfacePaths.LAUNCHER_DB,
                WatchfacePaths.ENGINE_DB, WatchfacePaths.COMPLICATIONS_DB}) {
            if (new File(path + "-wal").length() > 0 || new File(path + "-journal").length() > 0) {
                return true;
            }
        }
        return false;
    }

    private static void requireSettledDbFiles() {
        if (hasPendingDbWrites()) {
            throw new IllegalStateException("桌面数据库仍有待落盘的记录，请稍后重试");
        }
    }

    private static File snapshotLiveFiles() throws IOException {
        requireSettledDbFiles();
        File snap = new File(WatchfacePaths.WFM_ROOT, "tx_snap_" + System.currentTimeMillis());
        if (!snap.mkdirs()) {
            throw new IOException("无法创建事务快照目录");
        }
        String[] paths = {
            WatchfacePaths.LAUNCHER_DB,
            WatchfacePaths.ENGINE_DB,
            WatchfacePaths.COMPLICATIONS_DB,
            WatchfacePaths.LAUNCHER_PREF_XML,
        };
        for (String p : paths) {
            File src = new File(p);
            if (src.isFile()) {
                WatchfacePaths.copyFile(src, WatchfacePaths.resolveChildSafe(snap, src.getName()));
            }
        }
        return snap;
    }

    private static void restoreLiveSnapshot(File snap, int launcherUid) {
        try {
            deleteSidecarFiles(WatchfacePaths.LAUNCHER_DB);
            deleteSidecarFiles(WatchfacePaths.ENGINE_DB);
            deleteSidecarFiles(WatchfacePaths.COMPLICATIONS_DB);
            String[] paths = {
                WatchfacePaths.LAUNCHER_DB,
                WatchfacePaths.ENGINE_DB,
                WatchfacePaths.COMPLICATIONS_DB,
                WatchfacePaths.LAUNCHER_PREF_XML,
            };
            for (String p : paths) {
                File dst = new File(p);
                File backup = new File(snap, dst.getName());
                if (backup.isFile()) {
                    WatchfacePaths.copyFile(backup, dst);
                }
            }
            fixLauncherFilePermissions(launcherUid);
        } catch (Exception ignored) {
        }
    }

    private static void deleteDirectoryQuietly(File dir) {
        try {
            if (dir != null && dir.exists()) {
                WatchfacePaths.deleteRecursivelySafe(new File(WatchfacePaths.WFM_ROOT), dir);
            }
        } catch (Exception ignored) {
        }
    }

    private static List<Row> readAllRows(SQLiteDatabase db) {
        List<Row> rows = new ArrayList<>();
        try (Cursor c = db.rawQuery(
                "SELECT _id, label, package_name, class_name, preview_res_id, "
                    + "small_preview_res_id, position, style_index, last_delete_time, "
                    + "wf_type, preview_path, preview_path_small, send_resource_completed, "
                    + "is_engine, pay_state FROM watch_face_info ORDER BY position ASC, _id ASC",
                null)) {
            while (c.moveToNext()) {
                Row r = new Row();
                r.id = c.getLong(0);
                r.label = c.getString(1);
                r.packageName = c.getString(2);
                r.className = c.getString(3);
                r.previewResId = c.getInt(4);
                r.smallPreviewResId = c.getInt(5);
                r.position = c.getInt(6);
                r.styleIndex = c.getInt(7);
                r.lastDeleteTime = c.getLong(8);
                r.wfType = c.getInt(9);
                r.previewPath = c.getString(10);
                r.previewPathSmall = c.getString(11);
                r.sendResourceCompleted = c.isNull(12) ? null : c.getInt(12);
                r.isEngine = c.getInt(13);
                r.payState = c.getInt(14);
                rows.add(r);
            }
        }
        return rows;
    }

    private static List<Row> readActiveRows(SQLiteDatabase db) {
        List<Row> all = readAllRows(db);
        List<Row> active = new ArrayList<>();
        for (Row r : all) {
            if (r.position >= 0) {
                active.add(r);
            }
        }
        return active;
    }

    private static List<Row> readMoreRows(SQLiteDatabase db) {
        List<Row> all = readAllRows(db);
        List<Row> more = new ArrayList<>();
        for (Row r : all) {
            if (r.position == -2) {
                more.add(r);
            }
        }
        return more;
    }

    private static Row findRow(SQLiteDatabase db, String pkg, String cls) {
        for (Row r : readAllRows(db)) {
            if (pkg.equals(r.packageName) && cls.equals(r.className)) {
                return r;
            }
        }
        return null;
    }

    private static Row findRowById(SQLiteDatabase db, long id) {
        for (Row r : readAllRows(db)) {
            if (r.id == id) {
                return r;
            }
        }
        return null;
    }

    private static int countRowsByPackage(SQLiteDatabase db, String pkg) {
        int count = 0;
        for (Row r : readAllRows(db)) {
            if (pkg.equals(r.packageName)) {
                count++;
            }
        }
        return count;
    }

    private static void updatePosition(SQLiteDatabase db, long id, int pos, long deleteTime) {
        ContentValues cv = new ContentValues();
        cv.put("position", pos);
        cv.put("last_delete_time", deleteTime);
        db.update("watch_face_info", cv, "_id=?", new String[] {String.valueOf(id)});
    }

    private static void insertAtSlotZeroWithCapacity(
            SQLiteDatabase db, int maxActiveSlots, Row target, String protectedComp) {
        List<Row> active = readActiveRows(db);
        List<Row> ordered = new ArrayList<>();
        ordered.add(target);
        for (Row r : active) {
            if (r.id != target.id) {
                ordered.add(r);
            }
        }
        long now = System.currentTimeMillis();
        while (ordered.size() > maxActiveSlots) {
            int demoteIdx = ordered.size() - 1;
            while (demoteIdx >= 0 && (ordered.get(demoteIdx).id == target.id
                    || ordered.get(demoteIdx).componentKey().equals(protectedComp))) {
                demoteIdx--;
            }
            if (demoteIdx < 0) {
                demoteIdx = ordered.size() - 1;
            }
            Row demoted = ordered.remove(demoteIdx);
            updatePosition(db, demoted.id, -2, now);
        }
        for (int i = 0; i < ordered.size(); i++) {
            updatePosition(db, ordered.get(i).id, i, 0L);
        }
    }

    private static void repackActivePositions(SQLiteDatabase db, int maxActiveSlots, String protectedComp) {
        repackActivePositions(db, maxActiveSlots, protectedComp, null);
    }

    private static void repackActivePositions(
            SQLiteDatabase db, int maxActiveSlots, String protectedComp, String secondaryProtected) {
        List<Row> active = readActiveRows(db);
        long now = System.currentTimeMillis();
        while (active.size() > maxActiveSlots) {
            int idx = active.size() - 1;
            while (idx >= 0) {
                String k = active.get(idx).componentKey();
                if (!k.equals(protectedComp) && !k.equals(secondaryProtected)) {
                    break;
                }
                idx--;
            }
            if (idx < 0) {
                idx = active.size() - 1;
            }
            Row demoted = active.remove(idx);
            updatePosition(db, demoted.id, -2, now);
        }
        for (int i = 0; i < active.size(); i++) {
            Row r = active.get(i);
            if (r.position != i || r.lastDeleteTime != 0L) {
                updatePosition(db, r.id, i, 0L);
            }
        }
    }

    private static Row pickFallbackRow(
            List<Row> activeRows, List<Row> moreRows, String excludeComp, Context ctx) {
        for (Row r : activeRows) {
            if (!r.componentKey().equals(excludeComp) && isRowUsable(ctx, r)) {
                return r;
            }
        }
        for (Row r : moreRows) {
            if (!r.componentKey().equals(excludeComp) && isRowUsable(ctx, r)) {
                return r;
            }
        }
        return null;
    }

    private static void verifyTargetResolvable(Context ctx, Row row) {
        if (!isRowUsable(ctx, row)) {
            throw new IllegalStateException("该表盘安装包或引擎资源已缺失，无法启用: " + row.packageName);
        }
    }

    private static boolean isRowUsable(Context ctx, Row row) {
        if (row.isEngine == 1) {
            return new File(WatchfacePaths.ENGINE_WF_DIR, row.packageName).isDirectory();
        }
        try {
            ctx.getPackageManager().getPackageInfo(row.packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static boolean tableExists(SQLiteDatabase db, String tableName) {
        try (Cursor c = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                new String[] {tableName})) {
            return c.moveToFirst();
        }
    }

    private static Document parseXml(File file) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setExpandEntityReferences(false);
        try {
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Exception ignored) {
            // Android's built-in Expat DocumentBuilderFactory does not expose Xerces features.
        }
        return dbf.newDocumentBuilder().parse(file);
    }

    private static String readPrefString(Document doc, String key) {
        NodeList list = doc.getElementsByTagName("string");
        for (int i = 0; i < list.getLength(); i++) {
            Node n = list.item(i);
            if (n instanceof Element) {
                Element el = (Element) n;
                if (key.equals(el.getAttribute("name"))) {
                    return el.getTextContent() == null ? "" : el.getTextContent().trim();
                }
            }
        }
        return "";
    }

    private static void setPrefString(Document doc, String key, String value) {
        NodeList list = doc.getElementsByTagName("string");
        for (int i = 0; i < list.getLength(); i++) {
            Node n = list.item(i);
            if (n instanceof Element) {
                Element el = (Element) n;
                if (key.equals(el.getAttribute("name"))) {
                    el.setTextContent(value);
                    return;
                }
            }
        }
        Element root = doc.getDocumentElement();
        Element newEl = doc.createElement("string");
        newEl.setAttribute("name", key);
        newEl.setTextContent(value);
        root.appendChild(newEl);
    }

    private static void removePrefKey(Document doc, String key) {
        NodeList list = doc.getElementsByTagName("string");
        for (int i = list.getLength() - 1; i >= 0; i--) {
            Node n = list.item(i);
            if (n instanceof Element) {
                Element el = (Element) n;
                if (key.equals(el.getAttribute("name"))) {
                    Node parent = el.getParentNode();
                    if (parent != null) {
                        parent.removeChild(el);
                    }
                }
            }
        }
    }

    private static void writeXmlAtomic(Document doc, File target) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".wfm.tmp");
        Transformer tf = TransformerFactory.newInstance().newTransformer();
        tf.setOutputProperty(OutputKeys.ENCODING, "utf-8");
        tf.setOutputProperty(OutputKeys.STANDALONE, "yes");
        tf.setOutputProperty(OutputKeys.INDENT, "yes");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            tf.transform(new DOMSource(doc), new StreamResult(fos));
            fos.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            WatchfacePaths.copyFile(tmp, target);
            tmp.delete();
        }
    }

    private static void validateComponentArgs(String pkg, String cls) {
        if (!WatchfacePaths.isSafePackageName(pkg)) {
            throw new IllegalArgumentException("非法包名: " + pkg);
        }
        if (WatchfacePaths.isEmpty(cls)) {
            throw new IllegalArgumentException("类名不能为空");
        }
    }

    private static String safeLabel(Row r) {
        return WatchfacePaths.isEmpty(r.label) ? r.packageName : r.label;
    }

    private static String sanitizeReason(String reason) {
        if (WatchfacePaths.isEmpty(reason)) {
            return "manual";
        }
        String cleaned = reason.replaceAll("[^A-Za-z0-9_-]", "");
        return cleaned.isEmpty() ? "manual" : cleaned.substring(0, Math.min(24, cleaned.length()));
    }
}
