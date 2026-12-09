package io.github.oww211.watch4bridge;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Supplies the Watch 3 Pro phone link sources when the port's cached status is incomplete. */
final class PhoneConnectionBridge {
    private static final String TAG = "Watch4Bridge";
    private static final String OAF = "com.heytap.wearable.launcher.colorconnect.oaf.LinkStatusManager";
    private static final int CONNECTED = 1;
    private static final int PHONE_UUID_TYPE = 0;

    private PhoneConnectionBridge() {
    }

    static void install(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> controller = loader.loadClass("m5.a");
        Method getState = controller.getMethod("u", int.class, Context.class, boolean.class);
        Field usesOaf = controller.getField("h");
        Class<?> manager = loader.loadClass(OAF);
        Method getManager = manager.getMethod("getInstance");
        Field accessoryManager = manager.getDeclaredField("mAccessoryManager");
        accessoryManager.setAccessible(true);
        Method getAccessories = accessoryManager.getType().getMethod("getConnectedAccessories");
        Method getUuidType = loader.loadClass("com.heytap.accessory.bean.PeerAccessory").getMethod("getUUIDType");
        AtomicBoolean reportedCorrection = new AtomicBoolean();
        AtomicBoolean reportedError = new AtomicBoolean();

        XposedBridge.hookMethod(getState, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable() || CONNECTED == (Integer) param.getResult()) {
                    reportedCorrection.set(false);
                    return;
                }
                try {
                    BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
                    if (bluetooth == null || !bluetooth.isEnabled()) return;
                    Context context = (Context) param.args[1];
                    String source;
                    if ((Boolean) param.args[2]) {
                        if (Settings.Global.getInt(context.getContentResolver(), "ancs_connect", -1) != CONNECTED) return;
                        source = "ANCS";
                    } else if (!usesOaf.getBoolean(param.thisObject)) {
                        if (Settings.System.getInt(context.getContentResolver(),
                                "link_service_device_connection_state", -1) != CONNECTED) return;
                        source = "legacy link service";
                    } else {
                        Object accessory = accessoryManager.get(getManager.invoke(null));
                        if (accessory == null || !hasConnectedPhone(getAccessories.invoke(accessory), getUuidType)) return;
                        source = "live OAF phone";
                    }
                    param.setResult(CONNECTED);
                    if (reportedCorrection.compareAndSet(false, true)) {
                        Log.i(TAG, "Phone link supplied by " + source);
                    }
                } catch (ReflectiveOperationException | RuntimeException error) {
                    if (reportedError.compareAndSet(false, true)) Log.w(TAG, "Phone link lookup failed", error);
                }
            }
        });
    }

    private static boolean hasConnectedPhone(Object accessories, Method getUuidType)
            throws ReflectiveOperationException {
        if (!(accessories instanceof List<?>)) return false;
        for (Object peer : (List<?>) accessories) {
            if (peer != null && PHONE_UUID_TYPE == (Integer) getUuidType.invoke(peer)) return true;
        }
        return false;
    }
}
