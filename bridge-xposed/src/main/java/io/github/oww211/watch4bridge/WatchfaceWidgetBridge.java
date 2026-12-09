package io.github.oww211.watch4bridge;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Adapts native widgets at A.291's MCU encoder, after Android has selected the Provider. */
final class WatchfaceWidgetBridge {
    private static final String CONCENTRIC =
            "com.custom.watchface.poc/com.custom.watchface.poc.WatchFaceServiceImpl";
    private static final String ALBUM =
            "com.custom.watchface.photoalbum/com.custom.watchface.photoalbum.WatchFaceServiceImpl";
    private static final String RING_SERVICE = "/com.heytap.wearable.watchface.pointgroup.WatchFaceServiceImpl";
    private static final String RING_HYBRID = "com.custom.watchface.ringhybrid" + RING_SERVICE;
    private static final String RING_WIDGETS = "com.custom.watchface.ringwidgets" + RING_SERVICE;

    private WatchfaceWidgetBridge() {
    }

    static void install(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> entry = loader.loadClass("t3.b");
        Field component = entry.getField("c");
        Field slot = entry.getField("b");
        Field mode = entry.getField("e");
        Method encode = loader.loadClass("c.a").getMethod("I", entry, int.class, int.class, boolean.class, int.class);
        Class<?> builder = encode.getReturnType();
        Class<?> size = loader.loadClass("com.heytap.wearable.launcher.mcu.WidgetProto$size");
        Object small = size.getField("SMALL").get(null);
        Method setType = builder.getMethod("setType", size);
        Method setPosId = builder.getMethod("setPosId", int.class);

        XposedBridge.hookMethod(encode, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                Object row = param.args[0];
                String face = (String) component.get(row);
                int id = slot.getInt(row);
                if (mcuSlot(face, id, mode.getInt(row)) < 0) {
                    param.setResult(null);
                    return;
                }
                if (CONCENTRIC.equals(face)) {
                    param.args[1] = id == 101 ? 272 : 271;
                    param.args[2] = id == 100 ? 103 : id == 101 ? 213 : 321;
                }
                if (CONCENTRIC.equals(face) || ALBUM.equals(face)) {
                    param.args[3] = false;
                    param.args[4] = 0xFFFFFFFF;
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                Object widget = param.getResult();
                if (widget == null) return;
                Object row = param.args[0];
                String face = (String) component.get(row);
                if (CONCENTRIC.equals(face)) {
                    setType.invoke(widget, small);
                } else if (ALBUM.equals(face)) {
                    int id = slot.getInt(row);
                    int mapped = mcuSlot(face, id, mode.getInt(row));
                    if (id != mapped) setPosId.invoke(widget, mapped);
                }
            }
        });
    }

    static int mcuSlot(String face, int slot, int mode) {
        if (mode < 0 || mode > 2) return -1;
        if (RING_HYBRID.equals(face) || RING_WIDGETS.equals(face)) {
            return slot >= 104 && slot <= 107 ? slot : -1;
        }
        if (CONCENTRIC.equals(face)) return slot >= 100 && slot <= 102 ? slot : -1;
        if (ALBUM.equals(face)) {
            if (slot < 100 || slot > 104) return -1;
            if (slot == 102 || slot == 103) return slot - 2;
        }
        return slot;
    }
}
