package io.github.oww211.watch4bridge;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Supplier;

/** Resolves missing card icons without changing the notification or its source. */
final class NotificationIconFallback {
    private static final String SDK = "com.heytap.wearable.systemui.notification.sdk.";
    private static final String PLATFORM = "key_extra_platform";
    private static final String LEGACY_CACHE_KEY = "key_extra_keystr";

    private final Field appContext;
    private final int genericIconId;
    private final Method createBitmap;
    private final Method getIconCache;
    private final Method cachedIcon;
    private final Method parseLargeKey;
    private final Method parseLarge144Key;
    private final Method stockAppIcon;
    private Bitmap genericIcon;
    private int genericDensity;

    NotificationIconFallback(ClassLoader loader) throws ReflectiveOperationException {
        appContext = loader.loadClass(SDK + "common.AppContext").getField("sAppContext");
        genericIconId = loader.loadClass(SDK + "R$drawable").getField("default_notification_icon_mini").getInt(null);
        createBitmap = loader.loadClass(SDK + "utils.BitmapUtils").getMethod("drawableToBitmap", Drawable.class);
        Class<?> cache = loader.loadClass(SDK + "common.NotificationIconCache");
        getIconCache = cache.getMethod("getInstance");
        cachedIcon = cache.getMethod("getIcon", String.class, String.class);
        Class<?> utils = loader.loadClass(SDK + "utils.NotificationUtils");
        parseLargeKey = utils.getMethod("parseLargeIconKey", Notification.class);
        parseLarge144Key = utils.getMethod("parseLargeIcon144Key", Notification.class);
        stockAppIcon = loader.loadClass(SDK + "common.AndroidIconManager").getMethod("getIconResId", String.class);
    }

    Bitmap resolve(Bitmap stock, Notification notification, String pkg) throws ReflectiveOperationException {
        Context context = (Context) appContext.get(null);
        if (context == null || notification == null) return stock;
        Bitmap generic = genericIcon(context);
        boolean appIconAllowed = canUseAndroidAppIcon(notification.extras);
        return choose(stock, generic,
                () -> notificationIcon(context, notification.getLargeIcon()),
                () -> lookupCache(notification, pkg, generic),
                () -> appIconAllowed ? builtInIcon(context, pkg) : null,
                () -> appIconAllowed ? installedIcon(context, pkg) : null,
                () -> notificationIcon(context, notification.getSmallIcon()));
    }

    private synchronized Bitmap genericIcon(Context context) {
        int density = context.getResources().getDisplayMetrics().densityDpi;
        if (genericIcon == null || genericDensity != density) {
            genericIcon = BitmapFactory.decodeResource(context.getResources(), genericIconId);
            genericDensity = density;
        }
        return genericIcon;
    }

    private Bitmap lookupCache(Notification notification, String pkg, Bitmap generic) {
        try {
            String key = (String) parseLargeKey.invoke(null, notification);
            String key144 = (String) parseLarge144Key.invoke(null, notification);
            Bundle extras = notification.extras;
            String legacyKey = extras == null ? "" : extras.getString(LEGACY_CACHE_KEY, "");
            Object cache = getIconCache.invoke(null);
            Bitmap result = getCached(cache, key144, key);
            if (usable(result, generic)) return result;
            // The Watch 3 bridge forwards _large images with their original package or notification key.
            if (!empty(pkg) && !pkg.equals(key)) {
                result = getCached(cache, "", pkg);
                if (usable(result, generic)) return result;
            }
            return empty(legacyKey) || legacyKey.equals(key) || legacyKey.equals(pkg)
                    ? null : getCached(cache, "", legacyKey);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private Bitmap getCached(Object cache, String key144, String key) throws ReflectiveOperationException {
        if (cache == null || (empty(key144) && empty(key))) return null;
        return (Bitmap) cachedIcon.invoke(cache, empty(key144) ? "" : key144, empty(key) ? "" : key);
    }

    private Bitmap builtInIcon(Context context, String pkg) {
        if (empty(pkg)) return null;
        try {
            int id = (Integer) stockAppIcon.invoke(null, pkg);
            return id == genericIconId ? null : BitmapFactory.decodeResource(context.getResources(), id);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private Bitmap installedIcon(Context context, String pkg) {
        if (empty(pkg)) return null;
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo app = pm.getApplicationInfo(pkg, 0);
            return app.icon == 0 ? null : bitmap(app.loadIcon(pm));
        } catch (PackageManager.NameNotFoundException | ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private Bitmap notificationIcon(Context context, Icon icon) {
        if (icon == null) return null;
        try {
            return bitmap(icon.loadDrawable(context));
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private Bitmap bitmap(Drawable drawable) throws ReflectiveOperationException {
        if (drawable instanceof BitmapDrawable) return ((BitmapDrawable) drawable).getBitmap();
        if (drawable == null || drawable.getIntrinsicWidth() <= 0 || drawable.getIntrinsicHeight() <= 0) return null;
        return (Bitmap) createBitmap.invoke(null, drawable);
    }

    static boolean canUseAndroidAppIcon(Bundle extras) {
        String source = extras == null ? "" : extras.getString(PLATFORM, "");
        return empty(source) || "watch".equals(source) || "android".equals(source) || "cloud".equals(source);
    }

    @SafeVarargs
    static Bitmap choose(Bitmap stock, Bitmap generic, Supplier<Bitmap>... alternatives) {
        if (usable(stock, generic)) return stock;
        for (Supplier<Bitmap> load : alternatives) {
            Bitmap bitmap = load.get();
            if (usable(bitmap, generic)) return bitmap;
        }
        return stock != null && !stock.isRecycled() ? stock : generic;
    }

    private static boolean usable(Bitmap icon, Bitmap generic) {
        if (icon == null || icon.isRecycled() || icon == generic) return false;
        return generic == null || generic.isRecycled()
                || icon.getWidth() != generic.getWidth() || icon.getHeight() != generic.getHeight()
                || !icon.sameAs(generic);
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }
}
