package io.github.oww211.watch4bridge;

import android.app.Notification;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * On-device Android 11 Binder/Parcel self-test for LegacyNotificationBridgeBinder.
 * Run via:
 *   CLASSPATH=/data/local/tmp/bridge.apk /system/bin/app_process32 /system/bin io.github.oww211.watch4bridge.BridgeSelfTest
 */
public final class BridgeSelfTest {
    public static void main(String[] args) throws Exception {
        ClassLoader mockCl = new ClassLoader(BridgeSelfTest.class.getClassLoader()) {
            @Override
            public Class<?> loadClass(String name) throws ClassNotFoundException {
                if (NotificationItemBridge.CLASS_NOTIFICATION_ITEM.equals(name)) {
                    return MockNotificationItem.class;
                }
                if (NotificationItemBridge.CLASS_BUILDER.equals(name)) {
                    return MockNotificationItem.Builder.class;
                }
                return super.loadClass(name);
            }
        };

        MockLegacyService legacySvc = new MockLegacyService();
        NotificationItemBridge itemBridge = new NotificationItemBridge(mockCl);
        LegacyNotificationBridgeBinder adapter = new LegacyNotificationBridgeBinder(legacySvc, itemBridge);

        // Verify interface descriptor
        assertEq(LegacyNotificationBridgeBinder.DESC_NEW_SVC, adapter.getInterfaceDescriptor(), "descriptor");

        // Register listener (txn 1)
        MockNewListener listener = new MockNewListener(mockCl);
        sendAddListener(adapter, listener);
        assertTrue(legacySvc.registeredCallback != null, "legacy callback registered");

        // Test all 9 commands -> Watch 3 transactions 2..10
        // 1) GET_HISTORY_LIST
        MockNewCallback cbList = new MockNewCallback();
        sendCmd(adapter, new Intent(LegacyNotificationBridgeBinder.ACTION_GET_HISTORY_LIST), cbList);
        assertEq(1, cbList.received.size(), "getHistoryList cb count");
        cbList.received.get(0).setExtrasClassLoader(mockCl);
        ArrayList<Parcelable> list = cbList.received.get(0).getParcelableArrayListExtra(LegacyNotificationBridgeBinder.EXTRA_ITEM_LIST);
        assertEq(1, list.size(), "getHistoryList item count");
        MockNotificationItem item0 = (MockNotificationItem) list.get(0);
        assertEq("0|com.test|42|t1|1000", item0.getKey(), "item0 key");
        assertEq("com.test", item0.getPackageName(), "item0 pkg");
        assertEq(123456789L, item0.getCreateTime(), "item0 createTime");

        // 2) SET_HISTORY_SHOWING
        Intent showIntent = new Intent(LegacyNotificationBridgeBinder.ACTION_SET_HISTORY_SHOWING);
        showIntent.putExtra(LegacyNotificationBridgeBinder.EXTRA_HISTORY_SHOWING, true);
        sendCmd(adapter, showIntent, null);
        assertTrue(legacySvc.lastShowing, "setHistoryShowing true");

        // 3) SHOW_NOTIFICATION_DETAIL (tests cache lookup preserving original count=7)
        Intent detailIntent = new Intent(LegacyNotificationBridgeBinder.ACTION_SHOW_NOTIFICATION_DETAIL);
        detailIntent.putExtra(LegacyNotificationBridgeBinder.EXTRA_ITEM, item0);
        sendCmd(adapter, detailIntent, null);
        assertTrue(legacySvc.lastDetail != null, "showDetail received");
        assertEq(7, legacySvc.lastDetail.count, "showDetail preserved cached count");

        // 4) CLICK_INDICATOR
        Intent clickInd = new Intent(LegacyNotificationBridgeBinder.ACTION_CLICK_INDICATOR);
        clickInd.putExtra(LegacyNotificationBridgeBinder.EXTRA_CATEGORY, "music");
        sendCmd(adapter, clickInd, null);
        assertEq("music", legacySvc.lastIndicatorCategory, "clickIndicator");

        // 5) REQUEST_UPDATE_INDICATOR
        sendCmd(adapter, new Intent(LegacyNotificationBridgeBinder.ACTION_REQUEST_UPDATE_INDICATOR), null);
        assertTrue(legacySvc.updateIndicatorRequested, "requestUpdateIndicator");

        // 6) REMOVE_HISTORY
        MockNewCallback cbRem = new MockNewCallback();
        Intent remIntent = new Intent(LegacyNotificationBridgeBinder.ACTION_REMOVE_HISTORY);
        remIntent.putExtra(LegacyNotificationBridgeBinder.EXTRA_ITEM, item0);
        sendCmd(adapter, remIntent, cbRem);
        assertTrue(cbRem.received.get(0).getBooleanExtra(LegacyNotificationBridgeBinder.EXTRA_RESULT, false), "removeHistory result");
        assertEq("0|com.test|42|t1|1000", legacySvc.lastRemoved.key, "removeHistory key");

        // 7) REMOVE_ALL_HISTORY
        MockNewCallback cbRemAll = new MockNewCallback();
        sendCmd(adapter, new Intent(LegacyNotificationBridgeBinder.ACTION_REMOVE_ALL_HISTORY), cbRemAll);
        assertTrue(cbRemAll.received.get(0).getBooleanExtra(LegacyNotificationBridgeBinder.EXTRA_RESULT, false), "removeAll result");

        // 8) CLEAN_UNREAD_STATUS
        MockNewCallback cbClean = new MockNewCallback();
        sendCmd(adapter, new Intent(LegacyNotificationBridgeBinder.ACTION_CLEAN_UNREAD_STATUS), cbClean);
        assertTrue(cbClean.received.get(0).getBooleanExtra(LegacyNotificationBridgeBinder.EXTRA_RESULT, false), "cleanUnread result");

        // 9) GET_UNREAD_STATUS
        MockNewCallback cbUnread = new MockNewCallback();
        sendCmd(adapter, new Intent(LegacyNotificationBridgeBinder.ACTION_GET_UNREAD_STATUS), cbUnread);
        assertTrue(cbUnread.received.get(0).getBooleanExtra(LegacyNotificationBridgeBinder.EXTRA_STATUS, false), "getUnread status");

        // Test all 10 Watch 3 callbacks -> Watch 4 listener intents
        HistoryRecordData sample = makeRecord("0|com.chat|99|tag9|1000", "com.chat", 99, 3);
        fireLegacyCb1(legacySvc.registeredCallback, sample);
        fireLegacyCb2(legacySvc.registeredCallback, Arrays.asList(sample));
        fireLegacyCb3(legacySvc.registeredCallback, sample, true);
        fireLegacyCb4(legacySvc.registeredCallback, Arrays.asList(sample));
        fireLegacyCbNoArg(legacySvc.registeredCallback, LegacyNotificationBridgeBinder.CB_ON_HISTORY_REMOVED_ALL);
        fireLegacyCbNoArg(legacySvc.registeredCallback, LegacyNotificationBridgeBinder.CB_ON_HISTORY_REMOVED_ALL_BALANCE);
        fireLegacyCbBool(legacySvc.registeredCallback, LegacyNotificationBridgeBinder.CB_ON_HISTORY_UNREAD_CHANGED, true);
        fireLegacyCbIcon(legacySvc.registeredCallback, "icon_k1", Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888));
        fireLegacyCbIndicator(legacySvc.registeredCallback, new String[]{"call"}, new String[]{"com.dialer"},
                new Bitmap[]{Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)});
        fireLegacyCbString(legacySvc.registeredCallback, LegacyNotificationBridgeBinder.CB_ON_TOLD_WILL_BE_REMOVED, "0|com.chat|99|tag9|1000");

        assertEq(10, listener.received.size(), "all 10 callbacks delivered");
        assertEq(LegacyNotificationBridgeBinder.ACTION_UPDATE_HISTORY_NOTIFICATION, listener.received.get(0).getAction(), "cb1");
        assertEq(LegacyNotificationBridgeBinder.ACTION_UPDATE_HISTORY_NOTIFICATION_LIST, listener.received.get(1).getAction(), "cb2");
        assertEq(LegacyNotificationBridgeBinder.ACTION_REMOVE_HISTORY_NOTIFICATION, listener.received.get(2).getAction(), "cb3");
        assertTrue(listener.received.get(2).getBooleanExtra(LegacyNotificationBridgeBinder.EXTRA_BY_USER, false), "cb3 byUser");
        assertEq(LegacyNotificationBridgeBinder.ACTION_REMOVE_HISTORY_NOTIFICATIONS, listener.received.get(3).getAction(), "cb4");
        assertEq(LegacyNotificationBridgeBinder.ACTION_REMOVE_ALL_HISTORY_NOTIFICATIONS, listener.received.get(4).getAction(), "cb5");
        assertEq(LegacyNotificationBridgeBinder.ACTION_REMOVE_ALL_HISTORY_NOTIFICATIONS_AS_BALANCE_CHANGE, listener.received.get(5).getAction(), "cb6");
        assertTrue(listener.received.get(6).getBooleanExtra(LegacyNotificationBridgeBinder.EXTRA_HISTORY_UNREAD, false), "cb7 unread");
        assertEq("_large", listener.received.get(7).getStringExtra(LegacyNotificationBridgeBinder.EXTRA_PICTURE_TYPE), "cb8 icon type");
        assertEq(1, listener.received.get(8).getParcelableArrayExtra(LegacyNotificationBridgeBinder.EXTRA_BITMAP_ARRAY).length, "cb9 indicator bitmaps");
        assertEq("0|com.chat|99|tag9|1000", listener.received.get(9).getStringExtra(LegacyNotificationBridgeBinder.EXTRA_NOTIFICATION_KEY), "cb10 key");

        testStatusBarMcuBridge();
        testNotificationIconFallback();

        System.out.println("BRIDGE_SELF_TEST=PASS (9 commands + 10 callbacks + cache + status bar + notification icons)");
    }

    private static void testNotificationIconFallback() {
        Bitmap generic = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        generic.eraseColor(Color.GRAY);
        Bitmap anotherGeneric = generic.copy(Bitmap.Config.ARGB_8888, false);
        Bitmap original = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        original.eraseColor(Color.RED);
        Bitmap cached = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        cached.eraseColor(Color.BLUE);
        Bitmap installed = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        installed.eraseColor(Color.GREEN);

        assertTrue(NotificationIconFallback.choose(original, generic,
                () -> { throw new AssertionError("native icon must skip fallback lookups"); }) == original,
                "native icon preserved");
        assertTrue(NotificationIconFallback.choose(anotherGeneric, generic,
                () -> original, () -> cached, () -> installed) == original, "embedded icon priority");
        assertTrue(NotificationIconFallback.choose(anotherGeneric, generic,
                () -> null, () -> cached, () -> installed) == cached, "legacy cache before app icons");
        assertTrue(NotificationIconFallback.choose(generic, generic,
                () -> anotherGeneric, () -> null, () -> installed) == installed, "valid app icon after defaults");
        assertTrue(NotificationIconFallback.choose(generic, generic, () -> null) == generic, "default without icon");
        assertTrue(NotificationIconFallback.canUseAndroidAppIcon(null), "legacy notifications without source");
        Bundle ios = new Bundle();
        ios.putString("key_extra_platform", "ios");
        assertTrue(!NotificationIconFallback.canUseAndroidAppIcon(ios), "iOS app IDs keep native interpretation");
    }

    private static void testStatusBarMcuBridge() {
        // 1) Watch 4 Pro default 15-tile sync (no eSIM, with FindPhone, scrambled order, DND=0, vib=true)
        List<StatusBarMcuBridge.StatusItem> w4NoEsim = new ArrayList<>();
        int[] scrambled = {13, 16, 14, 0, 11, 7, 5, 15, 3, 9, 8, 10, 4, 2, 12};
        for (int i = 0; i < scrambled.length; i++) {
            int id = scrambled[i];
            int st = (id == 0) ? 0 : (id == 15 ? 0 : (id == 5 ? 1 : (id == 9 ? 1 : 0)));
            long dt = (id == 2) ? 180L : 0L;
            w4NoEsim.add(new StatusBarMcuBridge.StatusItem(id, st, dt, i, 0));
        }
        byte[] w4Bytes = StatusBarMcuBridge.encodeSync(w4NoEsim, 0);
        StatusBarMcuBridge.SyncRewriteResult r1 = StatusBarMcuBridge.rewriteSyncButtons(w4Bytes, true);
        assertEq(Arrays.asList(0, 11, 2, 7, 5, 3, 9, 4, 8, 10, 6, 12, 13), r1.ids, "3Pro no-eSIM default order");
        assertTrue(!r1.hasEsim, "no eSIM");
        assertTrue(r1.hasFindPhone, "has FindPhone");
        StatusBarMcuBridge.SyncMessage dec1 = StatusBarMcuBridge.decodeSync(r1.payload);
        assertEq(13, dec1.items.size(), "decoded no-eSIM size");
        for (int i = 0; i < dec1.items.size(); i++) {
            assertEq(i, dec1.items.get(i).pos, "contiguous pos " + i);
            assertTrue(dec1.items.get(i).id >= 0 && dec1.items.get(i).id <= 13, "id in 0..13");
        }
        assertEq(0, dec1.items.get(0).id, "pos 0 is Wifi");
        assertEq(180L, dec1.items.get(2).data, "Brightness data preserved");
        assertEq(0, dec1.items.get(4).status, "MCU id=5 takes Watch 4 id=15 status (0), not broken SleepMode id=5 (1)");
        assertEq(1, dec1.items.get(6).status, "Bluetooth status preserved");
        assertEq(10, dec1.items.get(9).id, "pos 9 is Volume");
        assertEq(1, dec1.items.get(10).status, "Vibrate id=6 enabled when DND off");

        // 2) Watch 4 Pro 16-tile sync WITH eSIM + DND ON -> 14-tile stock 3Pro layout & Vibrate disabled (status=2)
        w4NoEsim.add(new StatusBarMcuBridge.StatusItem(1, 1, 0L, 15, 0));
        for (StatusBarMcuBridge.StatusItem it : w4NoEsim) {
            if (it.id == 15) {
                it.status = 1;
            }
        }
        byte[] w4EsimBytes = StatusBarMcuBridge.encodeSync(w4NoEsim, 0);
        StatusBarMcuBridge.SyncRewriteResult r2 = StatusBarMcuBridge.rewriteSyncButtons(w4EsimBytes, true);
        assertEq(Arrays.asList(0, 1, 11, 2, 7, 5, 3, 9, 4, 10, 8, 6, 12, 13), r2.ids, "3Pro with-eSIM default order");
        assertTrue(r2.hasEsim, "has eSIM");
        assertTrue(r2.dndOn, "DND on");
        StatusBarMcuBridge.SyncMessage dec2 = StatusBarMcuBridge.decodeSync(r2.payload);
        assertEq(14, dec2.items.size(), "decoded with-eSIM size");
        assertEq(1, dec2.items.get(5).status, "MCU id=5 DND=1");
        assertEq(2, dec2.items.get(11).status, "MCU id=6 Vibrate=2 (CLOSE_DISABLE) when DND=1");

        // 3) Outgoing single status & setting filters
        byte[] sSleep = StatusBarMcuBridge.encodeStatus(5, 1, 0L, 3, 0);
        byte[] sEdit = StatusBarMcuBridge.encodeStatus(14, 0, 0L, 14, 0);
        byte[] sFlash = StatusBarMcuBridge.encodeStatus(16, 1, 0L, 13, 0);
        byte[] sDnd = StatusBarMcuBridge.encodeStatus(15, 1, 0L, 4, 0);
        assertTrue(StatusBarMcuBridge.rewriteOutgoingStatus(1, sSleep, r2.posById) == null, "drop SleepMode 5");
        assertTrue(StatusBarMcuBridge.rewriteOutgoingStatus(1, sEdit, r2.posById) == null, "drop Edit 14");
        assertTrue(StatusBarMcuBridge.rewriteOutgoingStatus(1, sFlash, r2.posById) == null, "drop Flashlight 16");
        byte[] mapped7 = StatusBarMcuBridge.rewriteOutgoingStatus(7, sDnd, r2.posById);
        StatusBarMcuBridge.StatusItem m7 = StatusBarMcuBridge.decodeStatus(mapped7);
        assertEq(5, m7.id, "28/7 remaps 15 -> 5");
        assertEq(5, m7.pos, "28/7 updates pos to stock 3Pro eSIM pos (5)");

        byte[] setDnd = StatusBarMcuBridge.encodeSetting(15, 1, 0);
        StatusBarMcuBridge.SettingMessage setMapped = StatusBarMcuBridge.decodeSetting(
                StatusBarMcuBridge.rewriteOutgoingSetting(setDnd));
        assertEq(5, setMapped.id, "setting remaps 15 -> 5");
        assertEq(1, setMapped.enable, "setting enable preserved");
        assertTrue(StatusBarMcuBridge.rewriteOutgoingSetting(
                StatusBarMcuBridge.encodeSetting(5, 1, 0)) == null, "setting drops SleepMode 5");
    }

    private static HistoryRecordData makeRecord(String key, String pkg, int id, int count) {
        HistoryRecordData r = new HistoryRecordData();
        r.id = id;
        r.pkgName = pkg;
        r.tag = "t1";
        r.key = key;
        r.createTime = 123456789L;
        r.count = count;
        r.replyFlag = 1;
        r.notification = new Notification();
        return r;
    }

    private static void sendAddListener(IBinder adapter, IBinder listener) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_NEW_SVC);
            p.writeStrongBinder(listener);
            adapter.transact(LegacyNotificationBridgeBinder.TXN_NEW_ADD_LISTENER, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void sendCmd(IBinder adapter, Intent intent, IBinder cb) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_NEW_SVC);
            p.writeInt(1);
            intent.writeToParcel(p, 0);
            p.writeStrongBinder(cb);
            adapter.transact(LegacyNotificationBridgeBinder.TXN_NEW_ON_RECEIVE, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCb1(IBinder cb, HistoryRecordData rec) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            HistoryRecordData.writeNullable(p, rec);
            cb.transact(LegacyNotificationBridgeBinder.CB_ON_HISTORY_UPDATE, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCb2(IBinder cb, List<HistoryRecordData> list) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            HistoryRecordData.writeTypedList(p, list);
            cb.transact(LegacyNotificationBridgeBinder.CB_ON_HISTORY_UPDATE_LIST, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCb3(IBinder cb, HistoryRecordData rec, boolean byUser) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            HistoryRecordData.writeNullable(p, rec);
            p.writeInt(byUser ? 1 : 0);
            cb.transact(LegacyNotificationBridgeBinder.CB_ON_HISTORY_REMOVED, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCb4(IBinder cb, List<HistoryRecordData> list) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            HistoryRecordData.writeTypedList(p, list);
            cb.transact(LegacyNotificationBridgeBinder.CB_ON_HISTORY_REMOVED_LIST, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCbNoArg(IBinder cb, int txn) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            cb.transact(txn, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCbBool(IBinder cb, int txn, boolean val) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            p.writeInt(val ? 1 : 0);
            cb.transact(txn, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCbString(IBinder cb, int txn, String val) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            p.writeString(val);
            cb.transact(txn, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCbIcon(IBinder cb, String key, Bitmap bmp) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            p.writeString(key);
            p.writeInt(1);
            bmp.writeToParcel(p, 0);
            cb.transact(LegacyNotificationBridgeBinder.CB_ON_NOTIFICATION_ICON_UPDATE, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void fireLegacyCbIndicator(IBinder cb, String[] cats, String[] pkgs, Bitmap[] bmps) throws RemoteException {
        Parcel p = Parcel.obtain(); Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(LegacyNotificationBridgeBinder.DESC_LEGACY_CB);
            p.writeStringArray(cats);
            p.writeStringArray(pkgs);
            p.writeTypedArray(bmps, 0);
            cb.transact(LegacyNotificationBridgeBinder.CB_ON_INDICATOR_CHANGE, p, r, 0);
            r.readException();
        } finally { r.recycle(); p.recycle(); }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void assertEq(Object exp, Object act, String msg) {
        if (exp == null ? act != null : !exp.equals(act)) {
            throw new AssertionError("FAIL " + msg + ": expected=" + exp + " actual=" + act);
        }
    }

    private static final class MockLegacyService extends Binder {
        IBinder registeredCallback;
        boolean lastShowing;
        HistoryRecordData lastDetail;
        HistoryRecordData lastRemoved;
        String lastIndicatorCategory;
        boolean updateIndicatorRequested;

        @Override
        public String getInterfaceDescriptor() {
            return LegacyNotificationBridgeBinder.DESC_LEGACY_SVC;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            data.enforceInterface(LegacyNotificationBridgeBinder.DESC_LEGACY_SVC);
            switch (code) {
                case LegacyNotificationBridgeBinder.TXN_OLD_SET_CALLBACK:
                    registeredCallback = data.readStrongBinder();
                    reply.writeNoException();
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_GET_HISTORY_LIST:
                    reply.writeNoException();
                    HistoryRecordData.writeTypedList(reply, Arrays.asList(makeRecord("0|com.test|42|t1|1000", "com.test", 42, 7)));
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_SET_HISTORY_SHOWING:
                    lastShowing = data.readInt() != 0;
                    reply.writeNoException();
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_SHOW_DETAIL:
                    lastDetail = HistoryRecordData.readNullable(data);
                    reply.writeNoException();
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_CLICK_INDICATOR:
                    lastIndicatorCategory = data.readString();
                    reply.writeNoException();
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_REQUEST_UPDATE_INDICATOR:
                    updateIndicatorRequested = true;
                    reply.writeNoException();
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_REMOVE_HISTORY:
                    lastRemoved = HistoryRecordData.readNullable(data);
                    reply.writeNoException();
                    reply.writeInt(1);
                    return true;
                case LegacyNotificationBridgeBinder.TXN_OLD_REMOVE_HISTORY_ALL:
                case LegacyNotificationBridgeBinder.TXN_OLD_CLEAN_UNREAD:
                case LegacyNotificationBridgeBinder.TXN_OLD_GET_UNREAD:
                    reply.writeNoException();
                    reply.writeInt(1);
                    return true;
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    }

    private static final class MockNewListener extends Binder {
        final ClassLoader cl;
        final List<Intent> received = new ArrayList<>();

        MockNewListener(ClassLoader cl) {
            this.cl = cl;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            data.enforceInterface(LegacyNotificationBridgeBinder.DESC_NEW_LISTENER);
            Intent i = data.readInt() != 0 ? Intent.CREATOR.createFromParcel(data) : null;
            if (i != null) {
                i.setExtrasClassLoader(cl);
            }
            received.add(i);
            reply.writeNoException();
            return true;
        }
    }

    private static final class MockNewCallback extends Binder {
        final List<Intent> received = new ArrayList<>();

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            data.enforceInterface(LegacyNotificationBridgeBinder.DESC_NEW_CALLBACK);
            received.add(data.readInt() != 0 ? Intent.CREATOR.createFromParcel(data) : null);
            reply.writeNoException();
            return true;
        }
    }

    public static final class MockNotificationItem implements Parcelable {
        public static final Creator<MockNotificationItem> CREATOR = new Creator<MockNotificationItem>() {
            public MockNotificationItem createFromParcel(Parcel in) { return new MockNotificationItem(in); }
            public MockNotificationItem[] newArray(int size) { return new MockNotificationItem[size]; }
        };
        private String pkg, tag, key;
        private int id, replyFlag;
        private long createTime, postTime;
        private Notification notification;

        MockNotificationItem(Parcel in) {
            pkg = in.readString(); tag = in.readString(); key = in.readString();
            id = in.readInt(); replyFlag = in.readInt();
            createTime = in.readLong(); postTime = in.readLong();
            notification = in.readParcelable(Notification.class.getClassLoader());
        }

        private MockNotificationItem(Builder b) {
            pkg = b.pkg; tag = b.tag; key = b.key; id = b.id;
            replyFlag = b.replyFlag; createTime = b.createTime; postTime = b.postTime;
            notification = b.notification;
        }

        public int describeContents() { return 0; }
        public void writeToParcel(Parcel out, int flags) {
            out.writeString(pkg); out.writeString(tag); out.writeString(key);
            out.writeInt(id); out.writeInt(replyFlag);
            out.writeLong(createTime); out.writeLong(postTime);
            out.writeParcelable(notification, 0);
        }

        public int getId() { return id; }
        public String getPackageName() { return pkg; }
        public String getTag() { return tag; }
        public String getKey() { return key; }
        public long getCreateTime() { return createTime; }
        public long getPostTime() { return postTime; }
        public int getItemCount() { return 1; }
        public int getReplyFlag() { return replyFlag; }
        public Notification getNotification() { return notification; }
        public void setPostTime(long t) { postTime = t; }

        public static final class Builder {
            String pkg, tag, key; int id, replyFlag; long createTime, postTime; Notification notification;
            public Builder(String pkg, String tag, String key, int id) {
                this.pkg = pkg; this.tag = tag; this.key = key; this.id = id;
            }
            public Builder setNotification(Notification n) { this.notification = n; return this; }
            public Builder setCreateTime(long t) { this.createTime = t; return this; }
            public Builder setPostTime(long t) { this.postTime = t; return this; }
            public Builder setReplyFlag(int f) { this.replyFlag = f; return this; }
            public MockNotificationItem build() { return new MockNotificationItem(this); }
        }
    }
}
