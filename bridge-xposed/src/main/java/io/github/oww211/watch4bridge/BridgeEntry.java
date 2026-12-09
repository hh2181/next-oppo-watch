package io.github.oww211.watch4bridge;

import android.app.Notification;
import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Watch 4 Pro Launcher compatibility bridge for OPPO Watch 3 Pro (OWW211 / A.142).
 *
 * Scoped hooks:
 *  - com.heytap.wearable.launcher (active only when Watch 4 INotification SDK is present):
 *      1. Bidirectional INotification <-> IHistoryNotification Binder bridge
 *      2. PowerConsumerProvider checkIssues "count" -> "consumer_issues_count" bridge
 *      3. Legacy widget mode and slot mapping at the MCU encoder
 *      5. PkgSignatureUtils (p3.f) watchface plugin trust bridge for installed custom watchface APKs
 *      6. Suppress unsupported Watch 4 Pro MCU WidgetColor messages (27/33, 27/29) & post synthetic
 *         ActionMcuSync ACK so bs_launcher_transfering does not stall for 10-20s blocking MCU sleep
 *      7. Bidirectional Control Center (class 28) bridge: always sync stock Watch 3 Pro default
 *         MCU layout (adapting to live eSIM/FindPhone presence, ignoring Watch 4 Pro layout edits),
 *         map DND (Watch 4 id=15 <-> MCU id=5), and synthesize Vibrate (MCU id=6)
 *      8. Use live OAF or the stock link source when the phone status cache misses a connection
 *      9. Resolve original card icons when the legacy notification arrives without usable icon metadata
 *  - com.heytap.wearable.systemui (optional, only if user enables SystemUI in Vector scope):
 *      4. Allow android/vector_status ongoing status notification in OPPO NotificationCollectorService
 */
public final class BridgeEntry implements IXposedHookLoadPackage {
    private static final String TAG = "Watch4Bridge";
    private static final String PKG_LAUNCHER = "com.heytap.wearable.launcher";
    private static final String PKG_SYSTEMUI = "com.heytap.wearable.systemui";
    private static final String KEY_ALLOW_SYS_NOTIFY = "key_extra_request_allow_system_notify";

    private static final Map<IBinder, LegacyNotificationBridgeBinder> sWrapped =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> sAllowedWatchfacePkgs =
            Collections.synchronizedSet(new HashSet<>());
    private static final ThreadLocal<Boolean> sInStatusBarBridgeSend = new ThreadLocal<>();
    private static volatile Map<Integer, Integer> sStatusBarMcuPos = Collections.emptyMap();
    private static volatile boolean sLastDndOn = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (!"OWW211".equals(Build.MODEL) || !"OWW211_11_A.142".equals(Build.DISPLAY)) {
            return;
        }
        if (PKG_LAUNCHER.equals(lp.packageName)) {
            installLauncherHooks(lp.classLoader);
        } else if (PKG_SYSTEMUI.equals(lp.packageName)) {
            installSystemUiVectorNotifHook(lp.classLoader);
        }
    }

    private static void installLauncherHooks(ClassLoader cl) {
        Class<?> newNotifIface = XposedHelpers.findClassIfExists(
                LegacyNotificationBridgeBinder.DESC_NEW_SVC, cl);
        if (newNotifIface == null) {
            log("Loaded in Watch 3 Pro Launcher (INotification absent) — standby no-op");
            return;
        }
        log("Watch 4 Pro Launcher detected (INotification present) — arming compatibility hooks");

        NotificationItemBridge itemBridge;
        try {
            itemBridge = new NotificationItemBridge(cl);
        } catch (Throwable t) {
            logErr("Failed to initialize NotificationItemBridge", t);
            return;
        }

        installNotificationIconHook(cl, itemBridge);

        // Hook 1A: HistoryNotificationImpl$2.onServiceConnected(ComponentName, IBinder)
        // Virtual ServiceConnection interface override — immune to ART inlining.
        Class<?> connCls = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.systemui.notification.sdk.internal.HistoryNotificationImpl$2", cl);
        if (connCls != null) {
            try {
                XposedHelpers.findAndHookMethod(
                        connCls, "onServiceConnected", ComponentName.class, IBinder.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                IBinder raw = (IBinder) param.args[1];
                                IBinder adapted = maybeWrapLegacyBinder(raw, itemBridge);
                                if (adapted != raw) {
                                    param.args[1] = adapted;
                                }
                            }
                        });
                log("Hook 1A armed: HistoryNotificationImpl$2.onServiceConnected");
            } catch (Throwable t) {
                logErr("Hook 1A failed", t);
            }
        } else {
            log("Hook 1A target class not found; relying on Hook 1B");
        }

        // Hook 1B: INotification$Stub.asInterface(IBinder) — public static belt-and-suspenders guard.
        Class<?> stubCls = XposedHelpers.findClassIfExists(
                LegacyNotificationBridgeBinder.DESC_NEW_SVC + "$Stub", cl);
        if (stubCls != null) {
            try {
                XposedHelpers.findAndHookMethod(
                        stubCls, "asInterface", IBinder.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                IBinder raw = (IBinder) param.args[0];
                                IBinder adapted = maybeWrapLegacyBinder(raw, itemBridge);
                                if (adapted != raw) {
                                    param.args[0] = adapted;
                                }
                            }
                        });
                log("Hook 1B armed: INotification$Stub.asInterface");
            } catch (Throwable t) {
                logErr("Hook 1B failed", t);
            }
        }

        // Hook 2: Sidebar Battery card PowerConsumerProvider checkIssues ("count" -> "consumer_issues_count").
        try {
            XC_MethodHook powerHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) {
                        return;
                    }
                    Object res = param.getResult();
                    if (!(res instanceof Bundle)) {
                        return;
                    }
                    String method = null;
                    if (param.args.length == 3 && param.args[0] instanceof String) {
                        method = (String) param.args[0];
                    } else if (param.args.length == 4 && param.args[1] instanceof String) {
                        method = (String) param.args[1];
                    }
                    if ("checkIssues".equals(method)) {
                        Bundle b = (Bundle) res;
                        if (b.containsKey("count") && !b.containsKey("consumer_issues_count")) {
                            b.putInt("consumer_issues_count", b.getInt("count", 0));
                        }
                    }
                }
            };
            XposedHelpers.findAndHookMethod(ContentProviderClient.class, "call",
                    String.class, String.class, Bundle.class, powerHook);
            XposedHelpers.findAndHookMethod(ContentProviderClient.class, "call",
                    String.class, String.class, String.class, Bundle.class, powerHook);
            log("Hook 2 armed: PowerConsumerProvider checkIssues count bridge");
        } catch (Throwable t) {
            logErr("Hook 2 failed", t);
        }

        try {
            WatchfaceWidgetBridge.install(cl);
            log("Hook 3 armed: Watch 3 Pro MCU widget modes and slots");
        } catch (Throwable t) {
            logErr("Hook 3 failed", t);
        }

        // Hook 5: Watch 4 Pro PkgSignatureUtils (p3.f) watchface plugin trust bridge.
        // Restores Watch 3 Pro behavior where any installed watchface APK is discoverable/loadable
        // while preserving stock behavior for uninstalled/EngineWF package checks.
        installWatchFaceSignatureHook(cl);

        // Hook 6: Watch 3 Pro Apollo4 RTOS MCU does not recognize Watch 4 Pro WidgetColor
        // messages (class 27 msgId 33 sendAllColor & msgId 29 sendSingleColor). Suppress them and
        // immediately enqueue ActionMcuSync's synthetic color ACK so bs_launcher_transfering is
        // released in milliseconds instead of stalling 10-20s and blocking 5s screen-off MCU sleep.
        installMcuWidgetColorAckHook(cl);

        // Hook 7: Bidirectional Control Center (class 28) bridge. Always sync stock Watch 3 Pro
        // default MCU layout (adapting to live eSIM/FindPhone presence, ignoring Watch 4 Pro
        // Android layout/edit order), map DND (Watch 4 id=15 <-> MCU id=5), and handle Vibrate
        // (MCU id=6) against Watch 3 Pro IWearManager.
        installStatusBarMcuBridgeHook(cl);

        try {
            PhoneConnectionBridge.install(cl);
            log("Hook 8 armed: Watch 3 Pro phone link sources");
        } catch (Throwable t) {
            logErr("Hook 8 failed", t);
        }
    }

    private static void installStatusBarMcuBridgeHook(final ClassLoader cl) {
        final Class<?> mcuMgrCls = XposedHelpers.findClassIfExists("android.app.wear.McuManager", cl);
        final Class<?> sysMcuMgrCls = XposedHelpers.findClassIfExists("android.app.wear.SystemMcuManager", cl);
        final Class<?> mcuHelperCls = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.launcher.mcu.McuHelper", cl);
        final Class<?> mcuListenerIface = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.launcher.mcu.McuListener", cl);
        if (mcuMgrCls == null || sysMcuMgrCls == null || mcuHelperCls == null || mcuListenerIface == null) {
            log("Hook 7 skipped: McuManager/SystemMcuManager/McuHelper/McuListener missing");
            return;
        }

        int armedCount = 0;

        // Hook 7A: Outgoing classId == 28 at concrete boot-classpath SystemMcuManager.sendMessageToMcu(int, int, byte[])
        // (McuManager.sendMessageToMcu is an abstract-class stub overridden by SystemMcuManager).
        try {
            XposedHelpers.findAndHookMethod(sysMcuMgrCls, "sendMessageToMcu",
                    int.class, int.class, byte[].class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(sInStatusBarBridgeSend.get())) {
                                return;
                            }
                            int classId = (Integer) param.args[0];
                            if (classId != StatusBarMcuBridge.CLASS_STATUS_BAR) {
                                return;
                            }
                            int msgId = (Integer) param.args[1];
                            byte[] raw = (byte[]) param.args[2];
                            if (raw == null) {
                                return;
                            }
                            try {
                                if (msgId == StatusBarMcuBridge.MSG_HOST_STATUS_SYNC_REQ) {
                                    boolean vibrateOn = getWearVibrateMode();
                                    StatusBarMcuBridge.SyncRewriteResult res =
                                            StatusBarMcuBridge.rewriteSyncButtons(raw, vibrateOn);
                                    sStatusBarMcuPos = new HashMap<>(res.posById);
                                    sLastDndOn = res.dndOn;
                                    param.args[2] = res.payload;
                                    log("Hook 7 rewrote 28/5 -> stock 3Pro layout count=" + res.ids.size()
                                            + " esim=" + res.hasEsim
                                            + " find=" + res.hasFindPhone
                                            + " dnd=" + res.dndOn
                                            + " vib=" + vibrateOn
                                            + " ids=" + res.ids);
                                } else if (msgId == StatusBarMcuBridge.MSG_HOST_STATUS_UPDATE_REQ
                                        || msgId == StatusBarMcuBridge.MSG_MCU_STATUS_UPDATE_RESP
                                        || msgId == StatusBarMcuBridge.MSG_MCU_GET_ANDROID_STATUS_RESP) {
                                    StatusBarMcuBridge.StatusItem before = StatusBarMcuBridge.decodeStatus(raw);
                                    byte[] rewritten = StatusBarMcuBridge.rewriteOutgoingStatus(
                                            msgId, raw, sStatusBarMcuPos);
                                    if (rewritten == null) {
                                        param.setResult(Boolean.TRUE);
                                        return;
                                    }
                                    if (msgId == StatusBarMcuBridge.MSG_HOST_STATUS_UPDATE_REQ
                                            && before.id == StatusBarMcuBridge.ID_4PRO_DND) {
                                        boolean dndOn = (before.status == StatusBarMcuBridge.STATUS_OPEN);
                                        sLastDndOn = dndOn;
                                        param.setObjectExtra("syncVibrateAfterDnd", Boolean.valueOf(dndOn));
                                    }
                                    if (rewritten != raw) {
                                        param.args[2] = rewritten;
                                    }
                                } else if (msgId == StatusBarMcuBridge.MSG_HOST_STATUS_SETTING_REQ
                                        || msgId == StatusBarMcuBridge.MSG_HOST_GET_MCU_SETTING_REQ) {
                                    byte[] rewritten = StatusBarMcuBridge.rewriteOutgoingSetting(raw);
                                    if (rewritten == null) {
                                        param.setResult(Boolean.TRUE);
                                        return;
                                    }
                                    if (rewritten != raw) {
                                        param.args[2] = rewritten;
                                    }
                                }
                            } catch (Throwable t) {
                                logErr("Hook 7A error on 28/" + msgId, t);
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object extra = param.getObjectExtra("syncVibrateAfterDnd");
                            if (!(extra instanceof Boolean)) {
                                return;
                            }
                            boolean dndOn = (Boolean) extra;
                            try {
                                int vibStatus = StatusBarMcuBridge.computeVibrateStatus(
                                        dndOn, getWearVibrateMode());
                                byte[] vibBytes = StatusBarMcuBridge.encodeStatus(
                                        StatusBarMcuBridge.ID_3PRO_VIBRATE, vibStatus, 0L, 0, 0);
                                sendStatusBarBypass(param.thisObject,
                                        StatusBarMcuBridge.MSG_HOST_STATUS_UPDATE_REQ, vibBytes);
                            } catch (Throwable t) {
                                logErr("Hook 7A vibrate follow-up sync failed", t);
                            }
                        }
                    });
            armedCount++;
        } catch (Throwable t) {
            logErr("Hook 7A (McuManager class 28) failed", t);
        }

        // Hook 7B: Incoming classId == 28 via public McuHelper.setListener(int, McuListener) proxy.
        // Zero hardcoded obfuscated presenter names and immune to ART private-method inlining.
        try {
            XposedHelpers.findAndHookMethod(mcuHelperCls, "setListener",
                    int.class, mcuListenerIface,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int classId = (Integer) param.args[0];
                            final Object origListener = param.args[1];
                            if (classId != StatusBarMcuBridge.CLASS_STATUS_BAR || origListener == null) {
                                return;
                            }
                            if (Proxy.isProxyClass(origListener.getClass())) {
                                return;
                            }
                            Object wrapped = Proxy.newProxyInstance(
                                    cl,
                                    new Class<?>[]{mcuListenerIface},
                                    new InvocationHandler() {
                                        @Override
                                        public Object invoke(Object proxy, Method method, Object[] args)
                                                throws Throwable {
                                            if ("onReceiveFromMcu".equals(method.getName())
                                                    && args != null && args.length == 1 && args[0] != null) {
                                                if (handleIncomingStatusBarEvent(mcuMgrCls, args[0])) {
                                                    return null;
                                                }
                                            }
                                            return method.invoke(origListener, args);
                                        }
                                    });
                            param.args[1] = wrapped;
                            log("Hook 7B wrapped StatusBar McuListener (" + origListener.getClass().getName() + ")");
                        }
                    });
            armedCount++;
        } catch (Throwable t) {
            logErr("Hook 7B (McuHelper.setListener) failed", t);
        }

        log("Hook 7 armed (" + armedCount + " guards): Stock 3 Pro MCU Control Center bridge");
    }

    /**
     * Handles incoming classId == 28 DataEvent from Watch 3 Pro Apollo4 MCU.
     * Returns true if fully handled (should NOT be forwarded to Watch 4 Pro StatusBarPresenter).
     */
    private static boolean handleIncomingStatusBarEvent(Class<?> mcuMgrCls, Object dataEvent) {
        try {
            int classId = XposedHelpers.getIntField(dataEvent, "classId");
            if (classId != StatusBarMcuBridge.CLASS_STATUS_BAR) {
                return false;
            }
            int msgId = XposedHelpers.getIntField(dataEvent, "msgId");
            byte[] raw = (byte[]) XposedHelpers.getObjectField(dataEvent, "values");
            if (msgId == StatusBarMcuBridge.MSG_HOST_STATUS_SYNC_RESP) {
                StatusBarMcuBridge.SyncMessage ack = StatusBarMcuBridge.decodeSync(raw);
                log("Hook 7 MCU 28/6 ACK ret=" + ack.ret);
                return false;
            }
            if (raw == null) {
                return false;
            }
            if (msgId == StatusBarMcuBridge.MSG_MCU_STATUS_UPDATE_REQ) {
                StatusBarMcuBridge.StatusItem st = StatusBarMcuBridge.decodeStatus(raw);
                if (st.id == StatusBarMcuBridge.ID_3PRO_DND) {
                    boolean enable = (st.status == StatusBarMcuBridge.STATUS_OPEN);
                    sLastDndOn = enable;
                    setWearDisturbMode(enable);
                    byte[] rewritten = StatusBarMcuBridge.encodeStatus(
                            StatusBarMcuBridge.ID_4PRO_DND, st.status, st.data, st.pos, st.ret);
                    XposedHelpers.setObjectField(dataEvent, "values", rewritten);
                    log("Hook 7 MCU 28/4 id=5 -> setDisturbMode(" + enable + ") & forward id=15");
                    return false;
                }
                if (st.id == StatusBarMcuBridge.ID_3PRO_VIBRATE) {
                    boolean enable = (st.status % 2 == 1);
                    setWearVibrateMode(enable);
                    byte[] ack = StatusBarMcuBridge.encodeStatus(
                            StatusBarMcuBridge.ID_3PRO_VIBRATE, st.status, st.data, 0, 0);
                    Object mcuMgr = XposedHelpers.callStaticMethod(mcuMgrCls, "getInstance");
                    sendStatusBarBypass(mcuMgr, StatusBarMcuBridge.MSG_MCU_STATUS_UPDATE_RESP, ack);
                    log("Hook 7 MCU 28/4 id=6 -> setVibrateMode(" + enable + ") & sent 28/3 ACK");
                    return true;
                }
            } else if (msgId == StatusBarMcuBridge.MSG_MCU_GET_ANDROID_STATUS_REQ) {
                StatusBarMcuBridge.StatusItem st = StatusBarMcuBridge.decodeStatus(raw);
                if (st.id == StatusBarMcuBridge.ID_3PRO_DND) {
                    byte[] rewritten = StatusBarMcuBridge.encodeStatus(
                            StatusBarMcuBridge.ID_4PRO_DND, st.status, st.data, st.pos, st.ret);
                    XposedHelpers.setObjectField(dataEvent, "values", rewritten);
                    return false;
                }
                if (st.id == StatusBarMcuBridge.ID_3PRO_VIBRATE) {
                    int vibStatus = StatusBarMcuBridge.computeVibrateStatus(
                            sLastDndOn, getWearVibrateMode());
                    Integer cachedPos = sStatusBarMcuPos.get(StatusBarMcuBridge.ID_3PRO_VIBRATE);
                    int pos = cachedPos != null ? cachedPos : 10;
                    byte[] resp = StatusBarMcuBridge.encodeStatus(
                            StatusBarMcuBridge.ID_3PRO_VIBRATE, vibStatus, 0L, pos, 0);
                    Object mcuMgr = XposedHelpers.callStaticMethod(mcuMgrCls, "getInstance");
                    sendStatusBarBypass(mcuMgr, StatusBarMcuBridge.MSG_MCU_GET_ANDROID_STATUS_RESP, resp);
                    log("Hook 7 MCU 28/8 id=6 -> sent 28/7 status=" + vibStatus + " pos=" + pos);
                    return true;
                }
            } else if (msgId == StatusBarMcuBridge.MSG_MCU_STATUS_SETTING_REQ
                    || msgId == StatusBarMcuBridge.MSG_HOST_GET_MCU_SETTING_RESP) {
                StatusBarMcuBridge.SettingMessage msg = StatusBarMcuBridge.decodeSetting(raw);
                if (msg.id == StatusBarMcuBridge.ID_3PRO_DND) {
                    byte[] rewritten = StatusBarMcuBridge.encodeSetting(
                            StatusBarMcuBridge.ID_4PRO_DND, msg.enable, msg.extend);
                    XposedHelpers.setObjectField(dataEvent, "values", rewritten);
                }
            }
        } catch (Throwable t) {
            logErr("Hook 7B error handling incoming class 28 event", t);
        }
        return false;
    }

    private static void sendStatusBarBypass(Object mcuMgr, int msgId, byte[] payload) {
        if (mcuMgr == null || payload == null) {
            return;
        }
        sInStatusBarBridgeSend.set(Boolean.TRUE);
        try {
            XposedHelpers.callMethod(mcuMgr, "sendMessageToMcu",
                    StatusBarMcuBridge.CLASS_STATUS_BAR, msgId, payload);
        } finally {
            sInStatusBarBridgeSend.remove();
        }
    }

    private static Object getWearManagerInterface() {
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) smCls.getMethod("checkService", String.class)
                    .invoke(null, "wear.manager");
            if (binder == null) {
                return null;
            }
            Class<?> stubCls = Class.forName("android.os.IWearManager$Stub");
            return stubCls.getDeclaredMethod("asInterface", IBinder.class).invoke(null, binder);
        } catch (Throwable t) {
            logErr("Hook 7 getWearManagerInterface failed", t);
            return null;
        }
    }

    private static boolean getWearVibrateMode() {
        try {
            Object wm = getWearManagerInterface();
            if (wm == null) {
                return false;
            }
            Object r = wm.getClass().getDeclaredMethod("getVibrateMode").invoke(wm);
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
            logErr("Hook 7 getVibrateMode failed", t);
            return false;
        }
    }

    private static void setWearVibrateMode(boolean enable) {
        try {
            Object wm = getWearManagerInterface();
            if (wm != null) {
                wm.getClass().getDeclaredMethod("setVibrateMode", boolean.class).invoke(wm, enable);
            }
        } catch (Throwable t) {
            logErr("Hook 7 setVibrateMode failed", t);
        }
    }

    private static void setWearDisturbMode(boolean enable) {
        try {
            Object wm = getWearManagerInterface();
            if (wm != null) {
                wm.getClass().getDeclaredMethod("setDisturbMode", boolean.class).invoke(wm, enable);
            }
        } catch (Throwable t) {
            logErr("Hook 7 setDisturbMode failed", t);
        }
    }

    private static void installMcuWidgetColorAckHook(ClassLoader cl) {
        Class<?> compMgrCls = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.launcher.watchface.complications.c", cl);
        if (compMgrCls == null) {
            log("Hook 6 skipped: ComplicationManager (c) not found");
            return;
        }
        final Field workerField;
        final Method postMsgMethod;
        try {
            workerField = compMgrCls.getDeclaredField("f");
            if (!Modifier.isStatic(workerField.getModifiers())) {
                log("Hook 6 skipped: ComplicationManager.f is not static");
                return;
            }
            workerField.setAccessible(true);
            postMsgMethod = workerField.getType().getDeclaredMethod("b", int.class, int.class, int.class);
            if (postMsgMethod.getReturnType() != void.class) {
                log("Hook 6 skipped: worker.b(int,int,int) return type mismatch");
                return;
            }
            postMsgMethod.setAccessible(true);
        } catch (Throwable t) {
            logErr("Hook 6 worker introspection failed", t);
            return;
        }

        int armedCount = 0;

        // Hook 6A & 6B: McuHelper$Widget.sendAllColor / sendSingleColor
        Class<?> widgetHelperCls = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.launcher.mcu.McuHelper$Widget", cl);
        Class<?> allColorCls = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.launcher.mcu.WidgetProto$WatchFacesWidgetColor", cl);
        Class<?> singleColorCls = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.launcher.mcu.WidgetProto$WidgetColor", cl);
        if (widgetHelperCls != null && allColorCls != null) {
            try {
                XposedHelpers.findAndHookMethod(widgetHelperCls, "sendAllColor", allColorCls,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                param.setResult(null);
                                postSyntheticWidgetColorAck(workerField, postMsgMethod, 5, "sendAllColor");
                            }
                        });
                armedCount++;
            } catch (Throwable t) {
                logErr("Hook 6A (sendAllColor) failed", t);
            }
        }
        if (widgetHelperCls != null && singleColorCls != null) {
            try {
                XposedHelpers.findAndHookMethod(widgetHelperCls, "sendSingleColor", singleColorCls,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                param.setResult(null);
                                postSyntheticWidgetColorAck(workerField, postMsgMethod, 2, "sendSingleColor");
                            }
                        });
                armedCount++;
            } catch (Throwable t) {
                logErr("Hook 6B (sendSingleColor) failed", t);
            }
        }

        // Hook 6C: Belt-and-suspenders at concrete SystemMcuManager.sendMessageToMcu(int, int, byte[])
        // in case ART ever AOT-inlines sendAllColor/sendSingleColor into ActionMcuSync.
        Class<?> sysMcuMgrCls = XposedHelpers.findClassIfExists("android.app.wear.SystemMcuManager", cl);
        if (sysMcuMgrCls != null) {
            try {
                XposedHelpers.findAndHookMethod(sysMcuMgrCls, "sendMessageToMcu",
                        int.class, int.class, byte[].class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                int classId = (Integer) param.args[0];
                                if (classId != 27) {
                                    return;
                                }
                                int msgId = (Integer) param.args[1];
                                if (msgId == 33) {
                                    param.setResult(Boolean.TRUE);
                                    postSyntheticWidgetColorAck(workerField, postMsgMethod, 5, "SystemMcuManager(27,33)");
                                } else if (msgId == 29) {
                                    param.setResult(Boolean.TRUE);
                                    postSyntheticWidgetColorAck(workerField, postMsgMethod, 2, "SystemMcuManager(27,29)");
                                }
                            }
                        });
                armedCount++;
            } catch (Throwable t) {
                logErr("Hook 6C (SystemMcuManager) failed", t);
            }
        }

        log("Hook 6 armed (" + armedCount + " guards): MCU WidgetColor (27/33, 27/29) fast synthetic ACK");
    }

    private static void postSyntheticWidgetColorAck(
            Field workerField, Method postMsgMethod, int what, String source) {
        try {
            Object worker = workerField.get(null);
            if (worker == null) {
                log("Hook 6 warning: worker null when intercepting " + source);
                return;
            }
            postMsgMethod.invoke(worker, what, 1, 1);
            log("Hook 6 suppressed unsupported MCU WidgetColor (" + source + ") -> synthetic ACK what=" + what);
        } catch (Throwable t) {
            logErr("Hook 6 failed posting synthetic ACK for " + source, t);
        }
    }

    private static void installWatchFaceSignatureHook(ClassLoader cl) {
        Class<?> sigCls = XposedHelpers.findClassIfExists("p3.f", cl);
        if (sigCls == null) {
            log("Hook 5 skipped: p3.f not found");
            return;
        }
        try {
            Method mA = sigCls.getDeclaredMethod("a", byte[].class);
            Method mB = sigCls.getDeclaredMethod("b", Context.class, String.class);
            Method mC = sigCls.getDeclaredMethod("c", Context.class, String.class);
            if (mA.getReturnType() != String.class
                    || mB.getReturnType() != boolean.class
                    || mC.getReturnType() != boolean.class) {
                log("Hook 5 skipped: p3.f method signature mismatch");
                return;
            }
            XposedBridge.hookMethod(mC, createWatchFaceTrustHook("p3.f.c"));
            XposedBridge.hookMethod(mB, createWatchFaceTrustHook("p3.f.b"));
            log("Hook 5 armed: p3.f.b + p3.f.c installed watchface trust bridge");
        } catch (Throwable t) {
            logErr("Hook 5 failed", t);
        }
    }

    private static XC_MethodHook createWatchFaceTrustHook(final String source) {
        return new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable() || Boolean.TRUE.equals(param.getResult())) {
                    return;
                }
                if (param.args == null || param.args.length < 2) {
                    return;
                }
                Object arg0 = param.args[0];
                Object arg1 = param.args[1];
                if (!(arg0 instanceof Context) || !(arg1 instanceof String)) {
                    return;
                }
                Context ctx = (Context) arg0;
                String pkg = (String) arg1;
                if (isInstalledPackage(ctx, pkg)) {
                    param.setResult(Boolean.TRUE);
                    if (sAllowedWatchfacePkgs.add(pkg)) {
                        log("Hook 5 allowed installed watchface package (" + source + "): " + pkg);
                    }
                }
            }
        };
    }

    private static boolean isInstalledPackage(Context ctx, String pkg) {
        if (ctx == null || TextUtils.isEmpty(pkg)) {
            return false;
        }
        try {
            return ctx.getPackageManager().getPackageInfo(pkg, 0) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void installNotificationIconHook(ClassLoader loader, NotificationItemBridge items) {
        try {
            Class<?> utils = loader.loadClass("com.heytap.wearable.systemui.notification.sdk.utils.NotificationUtils");
            Method getLargeIcon = utils.getMethod("getLargeIcon", loader.loadClass(NotificationItemBridge.CLASS_NOTIFICATION_ITEM));
            NotificationIconFallback icons = new NotificationIconFallback(loader);
            AtomicBoolean reported = new AtomicBoolean();
            XposedBridge.hookMethod(getLargeIcon, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws ReflectiveOperationException {
                    Object item = param.args[0];
                    if (param.hasThrowable() || item == null || sWrapped.isEmpty()) return;
                    Bitmap stock = (Bitmap) param.getResult();
                    Bitmap resolved = icons.resolve(stock, items.notification(item), items.packageName(item));
                    if (resolved != null && resolved != stock) {
                        param.setResult(resolved);
                        if (reported.compareAndSet(false, true)) log("Recovered a legacy notification icon");
                    }
                }
            });
            log("Hook 9 armed: legacy notification icon fallback");
        } catch (Throwable error) {
            logErr("Hook 9 failed", error);
        }
    }

    private static IBinder maybeWrapLegacyBinder(IBinder raw, NotificationItemBridge itemBridge) {
        if (raw == null || raw instanceof LegacyNotificationBridgeBinder) {
            return raw;
        }
        try {
            String desc = raw.getInterfaceDescriptor();
            if (!LegacyNotificationBridgeBinder.DESC_LEGACY_SVC.equals(desc)) {
                return raw;
            }
            synchronized (sWrapped) {
                LegacyNotificationBridgeBinder existing = sWrapped.get(raw);
                if (existing != null) {
                    return existing;
                }
                LegacyNotificationBridgeBinder created = new LegacyNotificationBridgeBinder(raw, itemBridge);
                sWrapped.put(raw, created);
                log("Wrapped Watch 3 IHistoryNotification binder with INotification bridge");
                return created;
            }
        } catch (Throwable t) {
            logErr("Failed checking/wrapping notification binder", t);
            return raw;
        }
    }

    private static void installSystemUiVectorNotifHook(ClassLoader cl) {
        Class<?> collector = XposedHelpers.findClassIfExists(
                "com.heytap.wearable.systemui.notification.service.NotificationCollectorService", cl);
        if (collector == null) {
            return;
        }
        XC_MethodHook allowHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!(param.args[0] instanceof StatusBarNotification)) {
                    return;
                }
                StatusBarNotification sbn = (StatusBarNotification) param.args[0];
                if (!"android".equals(sbn.getPackageName())) {
                    return;
                }
                Notification n = sbn.getNotification();
                if (n == null || n.extras == null) {
                    return;
                }
                String ch = n.getChannelId();
                if ("vector_status".equals(ch) || "lsposed_status".equals(ch)) {
                    n.extras.putBoolean(KEY_ALLOW_SYS_NOTIFY, true);
                }
            }
        };
        try {
            XposedHelpers.findAndHookMethod(collector, "onNotificationPosted",
                    StatusBarNotification.class, allowHook);
            XposedHelpers.findAndHookMethod(collector, "onNotificationRemoved",
                    StatusBarNotification.class, allowHook);
            log("Hook 4 armed: SystemUI vector_status notification allow");
        } catch (Throwable t) {
            logErr("Hook 4 failed", t);
        }
    }

    private static void log(String msg) {
        Log.i(TAG, msg);
        XposedBridge.log(TAG + ": " + msg);
    }

    private static void logErr(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        XposedBridge.log(TAG + ": " + msg + " -> " + t);
    }
}
