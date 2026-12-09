package io.github.oww211.watchfacemanager;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import io.github.nextoppowatch.backend.DeviceCompatibility;

/** The OEM Launcher and its sidebar host both belong to Android's system UID. */
public final class SidebarWidgetEntry {
    static final String RESULT = "SIDEBAR_RESULT=";
    private static final int SIDEBAR_HOST = 32;
    private static final String[] OPTIONS = {
            AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
            AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
            AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY
    };

    private final Class<?> api;
    private final Object service;

    private SidebarWidgetEntry() throws Exception {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "appwidget");
        if (binder == null) throw new IllegalStateException("系统侧栏组件服务不可用");
        api = Class.forName("com.android.internal.appwidget.IAppWidgetService");
        service = Class.forName(api.getName() + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    public static void main(String[] args) throws Exception {
        DeviceCompatibility.requireSupported();
        if (Process.myUid() != 1000 || args.length != 1) throw new SecurityException("需要系统桌面的 UID");
        SidebarWidgetEntry widgets = new SidebarWidgetEntry();
        JSONObject result;
        if ("read".equals(args[0])) result = widgets.bindings();
        else {
            byte[] json = Base64.decode(args[0], Base64.NO_WRAP);
            result = widgets.restore(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        }
        System.out.println(RESULT + result);
    }

    private JSONObject bindings() throws Exception {
        String pkg = WatchfacePaths.LAUNCHER_PKG;
        JSONObject result = new JSONObject();
        int[] ids = (int[]) api.getMethod("getAppWidgetIdsForHost", String.class, int.class)
                .invoke(service, pkg, SIDEBAR_HOST);
        for (int id : ids) {
            AppWidgetProviderInfo info = (AppWidgetProviderInfo) api.getMethod("getAppWidgetInfo", String.class, int.class)
                    .invoke(service, pkg, id);
            if (info == null) continue;
            Bundle options = (Bundle) api.getMethod("getAppWidgetOptions", String.class, int.class)
                    .invoke(service, pkg, id);
            JSONObject saved = new JSONObject().put("provider", info.provider.flattenToString());
            for (String key : OPTIONS) if (options.containsKey(key)) saved.put(key, options.getInt(key));
            result.put(Integer.toString(id), saved);
        }
        return result;
    }

    private JSONObject restore(JSONObject saved) throws Exception {
        JSONObject existing = bindings();
        Set<Integer> used = new HashSet<>();
        for (Iterator<String> ids = saved.keys(); ids.hasNext();) {
            String id = ids.next();
            if (sameProvider(existing.optJSONObject(id), saved.getJSONObject(id))) used.add(Integer.parseInt(id));
        }
        JSONObject mapping = new JSONObject();
        for (Iterator<String> ids = saved.keys(); ids.hasNext();) {
            String id = ids.next();
            JSONObject entry = saved.getJSONObject(id);
            if (sameProvider(existing.optJSONObject(id), entry)) continue;
            ComponentName provider = ComponentName.unflattenFromString(entry.getString("provider"));
            if (provider == null) throw new IllegalArgumentException("侧栏组件标识错误");
            int newId = findUnused(existing, entry, used);
            if (newId == 0) newId = bind(provider, entry);
            // Keep the original database row when a provider is temporarily missing.
            if (newId == 0) continue;
            used.add(newId);
            mapping.put(id, newId);
        }
        return mapping;
    }

    private int bind(ComponentName provider, JSONObject entry) throws Exception {
        String pkg = WatchfacePaths.LAUNCHER_PKG;
        int id = (int) api.getMethod("allocateAppWidgetId", String.class, int.class).invoke(service, pkg, SIDEBAR_HOST);
        if (id <= 0) return 0;
        boolean bound = false;
        try {
            Bundle options = new Bundle();
            for (String key : OPTIONS) if (entry.has(key)) options.putInt(key, entry.getInt(key));
            bound = (boolean) api.getMethod("bindAppWidgetId", String.class, int.class, int.class,
                    ComponentName.class, Bundle.class).invoke(service, pkg, id, 0, provider, options);
            return bound ? id : 0;
        } finally {
            if (!bound) api.getMethod("deleteAppWidgetId", String.class, int.class).invoke(service, pkg, id);
        }
    }

    private static int findUnused(JSONObject existing, JSONObject target, Set<Integer> used) {
        for (Iterator<String> ids = existing.keys(); ids.hasNext();) {
            String id = ids.next();
            int value = Integer.parseInt(id);
            if (!used.contains(value) && sameProvider(existing.optJSONObject(id), target)) return value;
        }
        return 0;
    }

    private static boolean sameProvider(JSONObject actual, JSONObject expected) {
        return actual != null && actual.optString("provider").equals(expected.optString("provider"));
    }
}
