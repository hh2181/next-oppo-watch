package io.github.oww211.watchfacemanager;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.util.Xml;

import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class LauncherDatabase {
    static final String QUICK_DB = "quick_center.db";
    private static final String[] FILES = {
            "complications.db", "engine_watchface.db", "launcher.db", QUICK_DB
    };
    static final String PREFERENCES = "launcher_preference.xml";
    static final String[] PREFS = {PREFERENCES, "quick_center.xml"};
    static final String[] SIDECARS = {"-journal", "-wal", "-shm"};

    enum Generation {
        WATCH_3("3", "Watch 3 Pro · A.142", "Watch3Pro-A142.apk",
                "20cfd7adc581112783bdac4094241ffb4410d8afd9897443322415d624d29351",
                new int[]{4, 2, 8, 1}, new String[]{
                "8ee430e5cd11b8867ae581698ba54bdc", "031480c4a6f93abd0b2f656f9cc32cd4",
                "985487df08c310a42fe84946aee5734a", "6eed92fb2d0e1c63d64c901c1f30e537"}),
        WATCH_4("4", "Watch 4 Pro · A.291", "Watch4Pro-A291.apk",
                "9c051e29a8d1655f51a3a298bd1a67d51a03d5045824cad2013b5b8ba90d6305",
                new int[]{5, 2, 10, 2}, new String[]{
                "bc1b233a0ab23de8051fede2cc1a13b4", "4de60ef9aa32686ce2fa961d04385ea4",
                "f8ac1e8119d4d87da115261c01cb919e", "365a20d6fd7908cdd536b9425ebd42d0"});

        final String id;
        final String label;
        final String apk;
        final String sha256;
        final int[] versions;
        final String[] identities;

        Generation(String id, String label, String apk, String sha256, int[] versions, String[] identities) {
            this.id = id;
            this.label = label;
            this.apk = apk;
            this.sha256 = sha256;
            this.versions = versions;
            this.identities = identities;
        }

        static Generation fromId(String id) {
            for (Generation generation : values()) if (generation.id.equals(id)) return generation;
            return null;
        }
    }

    // OEM A.142 and A.291 Room schemas from the verified launcher-port baselines.
    private static final String ID = "_id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ";
    private static final String APP = "package_name TEXT, class_name TEXT, ";
    private static final String COMPLICATION = "CREATE TABLE complications (" + ID
            + "watch_face_complication_id INTEGER NOT NULL, watch_face_component TEXT, provider_component TEXT, "
            + "mode INTEGER NOT NULL, complication_action TEXT, complication_extras BLOB, "
            + "coordinate_x INTEGER NOT NULL, coordinate_y INTEGER NOT NULL, ";
    private static final String ENGINE = "CREATE TABLE engine_watchface_info (watchface_pkg TEXT NOT NULL, "
            + "engine_pkg TEXT, label TEXT, label_zh_cn TEXT, label_zh_hk TEXT, label_zh_tw TEXT, "
            + "preview_path TEXT, preview_path_small TEXT, version_code INTEGER NOT NULL, version_name TEXT, "
            + "install_time INTEGER NOT NULL, update_time INTEGER NOT NULL, ";
    private static final String FACES = "CREATE TABLE watch_face_info (" + ID + "label TEXT, " + APP
            + "preview_res_id INTEGER NOT NULL, small_preview_res_id INTEGER NOT NULL, position INTEGER NOT NULL, "
            + "style_index INTEGER NOT NULL, last_delete_time INTEGER NOT NULL, wf_type INTEGER NOT NULL, "
            + "preview_path TEXT, preview_path_small TEXT, send_resource_completed INTEGER, is_engine INTEGER NOT NULL, ";
    private static final String APPS = "CREATE TABLE all_apps_sort (" + ID + APP + "need_scanning INTEGER NOT NULL)";
    private static final String QUICK = "CREATE TABLE quick_center_table (" + ID + APP + "quick_type INTEGER NOT NULL)";
    private static final String QUICK_WIDGET = "CREATE TABLE quick_center_appwidgets_table (" + ID;
    private static final String[][] TABLES = {{"complications"}, {"engine_watchface_info"},
            {"all_apps_sort", "watch_face_info"}, {"quick_center_table", "quick_center_appwidgets_table"}};
    private static final String[][] SCHEMA_3 = {
            {COMPLICATION + "initDefault INTEGER NOT NULL DEFAULT 0)"},
            {ENGINE + "pay_state INTEGER NOT NULL, PRIMARY KEY(watchface_pkg))"},
            {APPS, FACES + "pay_state INTEGER NOT NULL)",
                    "CREATE UNIQUE INDEX index_watch_face_info_package_name_class_name "
                            + "ON watch_face_info (package_name, class_name)"},
            {QUICK, QUICK_WIDGET + "widget_id INTEGER NOT NULL)"}
    };
    private static final String[][] SCHEMA_4 = {
            {COMPLICATION + "replace_mode INTEGER NOT NULL, replace_id INTEGER NOT NULL, initDefault INTEGER NOT NULL)"},
            {ENGINE + "is_edit INTEGER NOT NULL, PRIMARY KEY(watchface_pkg))"},
            {APPS, FACES + "is_warning INTEGER NOT NULL, pay_state INTEGER NOT NULL, file_unique TEXT, is_edit INTEGER NOT NULL)"},
            {QUICK, QUICK_WIDGET + "card_type INTEGER NOT NULL, card_status INTEGER NOT NULL, widget_id INTEGER NOT NULL)"}
    };

    private LauncherDatabase() {}

    static void copyDatabases(File from, File to) throws IOException {
        for (String name : FILES) {
            WatchfacePaths.copyFile(new File(from, name), new File(to, name));
            for (String suffix : SIDECARS) {
                File auxiliary = new File(from, name + suffix);
                if (auxiliary.isFile()) WatchfacePaths.copyFile(auxiliary, new File(to, name + suffix));
            }
        }
    }

    static Generation identify(File directory, boolean seal) throws IOException {
        Set<Generation> matching = new LinkedHashSet<>();
        for (Generation generation : Generation.values()) matching.add(generation);
        for (int i = 0; i < FILES.length; i++) {
            File path = new File(directory, FILES[i]);
            if (!path.isFile()) throw new IOException("桌面数据库缺失：" + FILES[i]);
            try (SQLiteDatabase db = open(path, !seal)) {
                if (seal) {
                    try (Cursor checkpoint = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                        if (!checkpoint.moveToFirst() || checkpoint.getInt(0) != 0) {
                            throw new IOException("桌面数据尚未写入完成：" + FILES[i]);
                        }
                    }
                    if (!"delete".equalsIgnoreCase(string(db, "PRAGMA journal_mode=DELETE"))
                            || !"ok".equals(string(db, "PRAGMA integrity_check"))) {
                        throw new IOException("桌面数据损坏：" + FILES[i]);
                    }
                }
                int index = i;
                int version = db.getVersion();
                String identity = string(db, "SELECT identity_hash FROM room_master_table WHERE id=42");
                matching.removeIf(generation -> generation.versions[index] != version
                        || !generation.identities[index].equals(identity));
            }
        }
        if (matching.size() != 1) throw new IOException("桌面数据版本不一致");
        return matching.iterator().next();
    }

    static void migrate(File from, File to, Generation target) throws Exception {
        String[][] schema = target == Generation.WATCH_3 ? SCHEMA_3 : SCHEMA_4;
        for (int i = 0; i < FILES.length; i++) {
            try (SQLiteDatabase db = open(new File(to, FILES[i]), false)) {
                db.execSQL("ATTACH DATABASE ? AS prior", new Object[]{new File(from, FILES[i]).getPath()});
                db.beginTransaction();
                try {
                    for (String sql : schema[i]) db.execSQL(sql);
                    db.execSQL("CREATE TABLE android_metadata (locale TEXT)");
                    db.execSQL("INSERT INTO android_metadata SELECT locale FROM prior.android_metadata");
                    for (String table : TABLES[i]) copyRows(db, table);
                    db.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)");
                    db.execSQL("INSERT INTO room_master_table VALUES (42, ?)", new Object[]{target.identities[i]});
                    db.setVersion(target.versions[i]);
                    if (i == 2 && target == Generation.WATCH_3) fitWatch3Carousel(db, selectedFace(from));
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            }
        }
        for (String name : PREFS) {
            File source = new File(from, name);
            if (source.isFile()) WatchfacePaths.copyFile(source, new File(to, name));
        }
        if (identify(to, true) != target) throw new IOException("转换后的桌面数据版本不符");
    }

    static Set<String> sidebarIds(File directory) {
        Set<String> ids = new LinkedHashSet<>();
        try (SQLiteDatabase db = open(new File(directory, QUICK_DB), true);
             Cursor c = db.rawQuery("SELECT widget_id FROM quick_center_appwidgets_table WHERE widget_id>0", null)) {
            while (c.moveToNext()) ids.add(c.getString(0));
        }
        return ids;
    }

    static void remapSidebar(File path, JSONObject mapping) throws Exception {
        StringBuilder sql = new StringBuilder("UPDATE quick_center_appwidgets_table SET widget_id=CASE widget_id");
        List<Object> args = new ArrayList<>();
        for (Iterator<String> oldIds = mapping.keys(); oldIds.hasNext();) {
            String id = oldIds.next();
            sql.append(" WHEN ? THEN ?");
            args.add(Integer.parseInt(id));
            args.add(mapping.getInt(id));
        }
        sql.append(" ELSE widget_id END");
        try (SQLiteDatabase db = open(path, false)) {
            db.execSQL(sql.toString(), args.toArray());
        }
    }

    private static void copyRows(SQLiteDatabase db, String table) throws IOException {
        Set<String> source = columns(db, "prior", table);
        Set<String> target = columns(db, "main", table);
        List<String> expressions = new ArrayList<>();
        List<String> common = new ArrayList<>();
        for (String column : target) {
            if (source.contains(column)) {
                common.add(column);
                expressions.add(column);
            } else {
                switch (column) {
                    case "card_type": expressions.add("2"); break;
                    case "file_unique": expressions.add("NULL"); break;
                    case "card_status":
                    case "is_edit":
                    case "is_warning":
                    case "pay_state":
                    case "replace_id":
                    case "replace_mode": expressions.add("0"); break;
                    default: throw new IOException(table + " 缺少兼容字段 " + column);
                }
            }
        }
        db.execSQL("INSERT INTO main." + table + " (" + String.join(",", target) + ") SELECT "
                + String.join(",", expressions) + " FROM prior." + table);
        String projection = String.join(",", common);
        String before = "SELECT " + projection + " FROM prior." + table;
        String after = "SELECT " + projection + " FROM main." + table;
        if (count(db, "SELECT count(*) FROM prior." + table) != count(db, "SELECT count(*) FROM main." + table)
                || count(db, "SELECT count(*) FROM (" + before + " EXCEPT " + after + ")") != 0) {
            throw new IOException(table + " 的共同字段未完整迁移");
        }
        if (count(db, "SELECT count(*) FROM main.sqlite_master WHERE name='sqlite_sequence'") != 0
                && count(db, "SELECT count(*) FROM prior.sqlite_master WHERE name='sqlite_sequence'") != 0) {
            db.execSQL("INSERT INTO main.sqlite_sequence(name,seq) SELECT name,seq FROM prior.sqlite_sequence "
                    + "WHERE name=? AND NOT EXISTS (SELECT 1 FROM main.sqlite_sequence WHERE name=?)",
                    new Object[]{table, table});
            db.execSQL("UPDATE main.sqlite_sequence SET seq=max(seq, coalesce((SELECT seq "
                    + "FROM prior.sqlite_sequence WHERE name=?), 0)) WHERE name=?", new Object[]{table, table});
        }
    }

    private static void fitWatch3Carousel(SQLiteDatabase db, String selected) {
        List<Long> active = new ArrayList<>();
        Long selectedRow = null;
        try (Cursor c = db.rawQuery("SELECT _id, package_name, class_name FROM watch_face_info "
                + "WHERE position>=0 ORDER BY position, _id", null)) {
            while (c.moveToNext()) {
                long id = c.getLong(0);
                if (WatchfacePaths.componentKey(c.getString(1), c.getString(2)).equals(selected)) selectedRow = id;
                active.add(id);
            }
        }
        if (selectedRow != null && active.indexOf(selectedRow) >= 8) {
            active.remove(selectedRow);
            active.add(7, selectedRow);
        }
        for (int i = 0; i < active.size(); i++) {
            db.execSQL("UPDATE watch_face_info SET position=? WHERE _id=?",
                    new Object[]{i < 8 ? i : -2, active.get(i)});
        }
    }

    private static String selectedFace(File directory) throws Exception {
        File prefs = new File(directory, PREFERENCES);
        if (!prefs.isFile()) return "";
        try (FileInputStream in = new FileInputStream(prefs)) {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(in, "UTF-8");
            for (int ev = parser.next(); ev != XmlPullParser.END_DOCUMENT; ev = parser.next()) {
                if (ev == XmlPullParser.START_TAG && "string".equals(parser.getName())
                        && "sp_present_watch_face".equals(parser.getAttributeValue(null, "name"))) {
                    return parser.nextText();
                }
            }
        }
        return "";
    }

    private static Set<String> columns(SQLiteDatabase db, String schema, String table) {
        Set<String> result = new LinkedHashSet<>();
        try (Cursor cursor = db.rawQuery("PRAGMA " + schema + ".table_info(" + table + ")", null)) {
            while (cursor.moveToNext()) result.add(cursor.getString(1));
        }
        return result;
    }

    private static String string(SQLiteDatabase db, String query) {
        return DatabaseUtils.stringForQuery(db, query, null);
    }

    private static long count(SQLiteDatabase db, String query) {
        return DatabaseUtils.longForQuery(db, query, null);
    }

    private static SQLiteDatabase open(File file, boolean readOnly) {
        int flags = readOnly ? SQLiteDatabase.OPEN_READONLY : SQLiteDatabase.CREATE_IF_NECESSARY;
        return SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, flags | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
    }
}
