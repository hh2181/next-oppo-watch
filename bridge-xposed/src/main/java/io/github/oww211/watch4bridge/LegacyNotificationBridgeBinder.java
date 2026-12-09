package io.github.oww211.watch4bridge;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bidirectional Binder protocol bridge:
 *   Watch 4 Launcher (INotification / INotificationListener / ICallback / NotificationItem)
 *     <-->
 *   Watch 3 SystemUI (IHistoryNotification / IHistoryNotificationCallback / HistoryRecord)
 */
final class LegacyNotificationBridgeBinder extends Binder {
    private static final String TAG = "Watch4Bridge.Notif";

    static final String DESC_LEGACY_SVC =
            "com.heytap.wearable.systemui.notification.sdk.IHistoryNotification";
    static final String DESC_LEGACY_CB =
            "com.heytap.wearable.systemui.notification.sdk.IHistoryNotificationCallback";
    static final String DESC_NEW_SVC =
            "com.heytap.wearable.systemui.notification.sdk.INotification";
    static final String DESC_NEW_LISTENER =
            "com.heytap.wearable.systemui.notification.sdk.INotificationListener";
    static final String DESC_NEW_CALLBACK =
            "com.heytap.wearable.systemui.notification.sdk.ICallback";

    // Watch 4 INotification transactions
    static final int TXN_NEW_ADD_LISTENER = 1;
    static final int TXN_NEW_ON_RECEIVE = 2;

    // Watch 3 IHistoryNotification transactions
    static final int TXN_OLD_SET_CALLBACK = 1;
    static final int TXN_OLD_GET_HISTORY_LIST = 2;
    static final int TXN_OLD_SET_HISTORY_SHOWING = 3;
    static final int TXN_OLD_SHOW_DETAIL = 4;
    static final int TXN_OLD_CLICK_INDICATOR = 5;
    static final int TXN_OLD_REQUEST_UPDATE_INDICATOR = 6;
    static final int TXN_OLD_REMOVE_HISTORY = 7;
    static final int TXN_OLD_REMOVE_HISTORY_ALL = 8;
    static final int TXN_OLD_CLEAN_UNREAD = 9;
    static final int TXN_OLD_GET_UNREAD = 10;

    // Watch 3 IHistoryNotificationCallback transactions
    static final int CB_ON_HISTORY_UPDATE = 1;
    static final int CB_ON_HISTORY_UPDATE_LIST = 2;
    static final int CB_ON_HISTORY_REMOVED = 3;
    static final int CB_ON_HISTORY_REMOVED_LIST = 4;
    static final int CB_ON_HISTORY_REMOVED_ALL = 5;
    static final int CB_ON_HISTORY_REMOVED_ALL_BALANCE = 6;
    static final int CB_ON_HISTORY_UNREAD_CHANGED = 7;
    static final int CB_ON_NOTIFICATION_ICON_UPDATE = 8;
    static final int CB_ON_INDICATOR_CHANGE = 9;
    static final int CB_ON_TOLD_WILL_BE_REMOVED = 10;

    // Watch 4 Intent actions (requests)
    static final String ACTION_GET_HISTORY_LIST =
            "com.heytap.wearable.systemui.notification.intent.action.GET_HISTORY_LIST";
    static final String ACTION_SET_HISTORY_SHOWING =
            "com.heytap.wearable.systemui.notification.intent.action.SET_HISTORY_SHOWING";
    static final String ACTION_SHOW_NOTIFICATION_DETAIL =
            "com.heytap.wearable.systemui.notification.intent.action.SHOW_NOTIFICATION_DETAIL";
    static final String ACTION_CLICK_INDICATOR =
            "com.heytap.wearable.systemui.notification.intent.action.CLICK_INDICATOR";
    static final String ACTION_REQUEST_UPDATE_INDICATOR =
            "com.heytap.wearable.systemui.notification.intent.action.REQUEST_UPDATE_INDICATOR";
    static final String ACTION_REMOVE_HISTORY =
            "com.heytap.wearable.systemui.notification.intent.action.REMOVE_HISTORY";
    static final String ACTION_REMOVE_ALL_HISTORY =
            "com.heytap.wearable.systemui.notification.intent.action.REMOVE_ALL_HISTORY";
    static final String ACTION_CLEAN_UNREAD_STATUS =
            "com.heytap.wearable.systemui.notification.intent.action.CLEAN_UNREAD_STATUS";
    static final String ACTION_GET_UNREAD_STATUS =
            "com.heytap.wearable.systemui.notification.intent.action.GET_UNREAD_STATUS";

    // Watch 4 Intent actions (callbacks)
    static final String ACTION_UPDATE_HISTORY_NOTIFICATION =
            "com.heytap.wearable.systemui.notification.intent.action.UPDATE_HISTORY_NOTIFICATION";
    static final String ACTION_UPDATE_HISTORY_NOTIFICATION_LIST =
            "com.heytap.wearable.systemui.notification.intent.action.UPDATE_HISTORY_NOTIFICATION_LIST";
    static final String ACTION_REMOVE_HISTORY_NOTIFICATION =
            "com.heytap.wearable.systemui.notification.intent.action.REMOVE_HISTORY_NOTIFICATION";
    static final String ACTION_REMOVE_HISTORY_NOTIFICATIONS =
            "com.heytap.wearable.systemui.notification.intent.action.REMOVE_HISTORY_NOTIFICATIONS";
    static final String ACTION_REMOVE_ALL_HISTORY_NOTIFICATIONS =
            "com.heytap.wearable.systemui.notification.intent.action.REMOVE_ALL_HISTORY_NOTIFICATIONS";
    static final String ACTION_REMOVE_ALL_HISTORY_NOTIFICATIONS_AS_BALANCE_CHANGE =
            "com.heytap.wearable.systemui.notification.intent.action.REMOVE_ALL_HISTORY_NOTIFICATIONS_AS_BALANCE_CHANGE";
    static final String ACTION_UNREAD_HISTORY_NOTIFICATION =
            "com.heytap.wearable.systemui.notification.intent.action.UNREAD_HISTORY_NOTIFICATION";
    static final String ACTION_UPDATE_ICON_HISTORY_NOTIFICATION =
            "com.heytap.wearable.systemui.notification.intent.action.UPDATE_ICON_HISTORY_NOTIFICATION";
    static final String ACTION_UPDATE_INDICATOR_NOTIFICATION =
            "com.heytap.wearable.systemui.notification.intent.action.UPDATE_INDICATOR_NOTIFICATION";
    static final String ACTION_TELL_NOTIFICATION_WILL_BE_REMOVED =
            "com.heytap.wearable.systemui.notification.intent.action.TELL_NOTIFICATION_WILL_BE_REMOVED";

    // Extra keys (verified against Watch 4 Constants.java & HistoryNotificationImpl.java)
    static final String EXTRA_ITEM = "notification_item";
    static final String EXTRA_ITEM_LIST = "notification_item_list";
    static final String EXTRA_HISTORY_SHOWING = "history_showing";
    static final String EXTRA_CATEGORY = "notification_category";
    static final String EXTRA_RESULT = "result";
    static final String EXTRA_STATUS = "status";
    static final String EXTRA_BY_USER = "by_user";
    static final String EXTRA_HISTORY_UNREAD = "history_unread";
    static final String EXTRA_PICTURE_KEY = "picture_key";
    static final String EXTRA_PICTURE_TYPE = "picture_type";
    static final String EXTRA_PICTURE_BITMAP = "picture_bitmap";
    static final String PICTURE_TYPE_LARGE = "_large";
    static final String EXTRA_CATEGORY_ARRAY = "category_array";
    static final String EXTRA_PACKAGE_ARRAY = "package_array";
    static final String EXTRA_BITMAP_ARRAY = "bitmap_array";
    static final String EXTRA_NOTIFICATION_KEY = "notification_key";

    private static final int MAX_CACHE_ENTRIES = 128;

    private final IBinder legacyRemote;
    private final NotificationItemBridge itemBridge;
    private final ConcurrentHashMap<String, HistoryRecordData> recordCache = new ConcurrentHashMap<>();
    private final LegacyCallbackStub legacyCallbackStub = new LegacyCallbackStub();
    private volatile IBinder newListenerBinder;
    private volatile boolean legacyCallbackRegistered;

    LegacyNotificationBridgeBinder(IBinder legacyRemote, NotificationItemBridge itemBridge) {
        this.legacyRemote = legacyRemote;
        this.itemBridge = itemBridge;
        try {
            legacyRemote.linkToDeath(() -> {
                Log.w(TAG, "Legacy Watch 3 IHistoryNotification binder died; clearing cache");
                recordCache.clear();
                legacyCallbackRegistered = false;
            }, 0);
        } catch (Throwable t) {
            Log.w(TAG, "linkToDeath failed (non-fatal): " + t);
        }
    }

    @Override
    public String getInterfaceDescriptor() {
        return DESC_NEW_SVC;
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            reply.writeString(DESC_NEW_SVC);
            return true;
        }
        if (code == TXN_NEW_ADD_LISTENER) {
            data.enforceInterface(DESC_NEW_SVC);
            IBinder listener = data.readStrongBinder();
            handleAddListener(listener);
            reply.writeNoException();
            return true;
        }
        if (code == TXN_NEW_ON_RECEIVE) {
            data.enforceInterface(DESC_NEW_SVC);
            Intent intent = data.readInt() != 0 ? Intent.CREATOR.createFromParcel(data) : null;
            IBinder callback = data.readStrongBinder();
            if (intent != null) {
                intent.setExtrasClassLoader(itemBridge.getClassLoader());
            }
            handleCommand(intent, callback);
            reply.writeNoException();
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }

    private void handleAddListener(IBinder listener) throws RemoteException {
        this.newListenerBinder = listener;
        if (listener == null) {
            return;
        }
        if (!legacyCallbackRegistered) {
            Parcel p = Parcel.obtain();
            Parcel r = Parcel.obtain();
            try {
                p.writeInterfaceToken(DESC_LEGACY_SVC);
                p.writeStrongBinder(legacyCallbackStub);
                legacyRemote.transact(TXN_OLD_SET_CALLBACK, p, r, 0);
                r.readException();
                legacyCallbackRegistered = true;
                Log.i(TAG, "Registered Watch 3 IHistoryNotificationCallback via bridge");
            } finally {
                r.recycle();
                p.recycle();
            }
        }
    }

    private void handleCommand(Intent intent, IBinder callback) throws RemoteException {
        if (intent == null || intent.getAction() == null) {
            Log.w(TAG, "handleCommand: null intent or action");
            return;
        }
        String action = intent.getAction();
        try {
            switch (action) {
                case ACTION_GET_HISTORY_LIST: {
                    List<HistoryRecordData> recs = callLegacyGetHistoryList();
                    cacheRecords(recs, true);
                    ArrayList<Parcelable> items = itemBridge.toNotificationItemList(recs);
                    Intent resp = new Intent(ACTION_GET_HISTORY_LIST);
                    resp.putParcelableArrayListExtra(EXTRA_ITEM_LIST, items);
                    deliverIntent(callback, DESC_NEW_CALLBACK, resp);
                    break;
                }
                case ACTION_SET_HISTORY_SHOWING: {
                    boolean showing = intent.getBooleanExtra(EXTRA_HISTORY_SHOWING, false);
                    callLegacyBoolArgVoid(TXN_OLD_SET_HISTORY_SHOWING, showing);
                    break;
                }
                case ACTION_SHOW_NOTIFICATION_DETAIL: {
                    Parcelable item = intent.getParcelableExtra(EXTRA_ITEM);
                    HistoryRecordData rec = itemBridge.toHistoryRecord(item, recordCache);
                    callLegacyRecordVoid(TXN_OLD_SHOW_DETAIL, rec);
                    break;
                }
                case ACTION_CLICK_INDICATOR: {
                    String category = intent.getStringExtra(EXTRA_CATEGORY);
                    callLegacyStringVoid(TXN_OLD_CLICK_INDICATOR, category);
                    break;
                }
                case ACTION_REQUEST_UPDATE_INDICATOR: {
                    callLegacyNoArgVoid(TXN_OLD_REQUEST_UPDATE_INDICATOR);
                    break;
                }
                case ACTION_REMOVE_HISTORY: {
                    Parcelable item = intent.getParcelableExtra(EXTRA_ITEM);
                    HistoryRecordData rec = itemBridge.toHistoryRecord(item, recordCache);
                    boolean ok = callLegacyRecordBool(TXN_OLD_REMOVE_HISTORY, rec);
                    if (ok && rec != null && rec.key != null) {
                        recordCache.remove(rec.key);
                    }
                    Intent resp = new Intent(ACTION_REMOVE_HISTORY);
                    resp.putExtra(EXTRA_RESULT, ok);
                    deliverIntent(callback, DESC_NEW_CALLBACK, resp);
                    break;
                }
                case ACTION_REMOVE_ALL_HISTORY: {
                    boolean ok = callLegacyNoArgBool(TXN_OLD_REMOVE_HISTORY_ALL);
                    Intent resp = new Intent(ACTION_REMOVE_ALL_HISTORY);
                    resp.putExtra(EXTRA_RESULT, ok);
                    deliverIntent(callback, DESC_NEW_CALLBACK, resp);
                    break;
                }
                case ACTION_CLEAN_UNREAD_STATUS: {
                    boolean ok = callLegacyNoArgBool(TXN_OLD_CLEAN_UNREAD);
                    Intent resp = new Intent(ACTION_CLEAN_UNREAD_STATUS);
                    resp.putExtra(EXTRA_RESULT, ok);
                    deliverIntent(callback, DESC_NEW_CALLBACK, resp);
                    break;
                }
                case ACTION_GET_UNREAD_STATUS: {
                    boolean unread = callLegacyNoArgBool(TXN_OLD_GET_UNREAD);
                    Intent resp = new Intent(ACTION_GET_UNREAD_STATUS);
                    resp.putExtra(EXTRA_STATUS, unread);
                    deliverIntent(callback, DESC_NEW_CALLBACK, resp);
                    break;
                }
                default:
                    Log.w(TAG, "Unhandled Watch 4 notification command: " + action);
                    break;
            }
        } catch (RemoteException re) {
            throw re;
        } catch (Throwable t) {
            Log.e(TAG, "Bridge error handling command " + action, t);
            deliverFailureFallback(action, callback);
        }
    }

    private void deliverFailureFallback(String action, IBinder callback) {
        if (callback == null) {
            return;
        }
        try {
            Intent resp = new Intent(action);
            if (ACTION_GET_HISTORY_LIST.equals(action)) {
                resp.putParcelableArrayListExtra(EXTRA_ITEM_LIST, new ArrayList<Parcelable>());
            } else if (ACTION_GET_UNREAD_STATUS.equals(action)) {
                resp.putExtra(EXTRA_STATUS, false);
            } else {
                resp.putExtra(EXTRA_RESULT, false);
            }
            deliverIntent(callback, DESC_NEW_CALLBACK, resp);
        } catch (Throwable ignored) {
        }
    }

    private List<HistoryRecordData> callLegacyGetHistoryList() throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            legacyRemote.transact(TXN_OLD_GET_HISTORY_LIST, p, r, 0);
            r.readException();
            return HistoryRecordData.readTypedList(r);
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private void callLegacyNoArgVoid(int txn) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            legacyRemote.transact(txn, p, r, 0);
            r.readException();
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private boolean callLegacyNoArgBool(int txn) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            legacyRemote.transact(txn, p, r, 0);
            r.readException();
            return r.readInt() != 0;
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private void callLegacyBoolArgVoid(int txn, boolean val) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            p.writeInt(val ? 1 : 0);
            legacyRemote.transact(txn, p, r, 0);
            r.readException();
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private void callLegacyStringVoid(int txn, String val) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            p.writeString(val);
            legacyRemote.transact(txn, p, r, 0);
            r.readException();
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private void callLegacyRecordVoid(int txn, HistoryRecordData rec) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            HistoryRecordData.writeNullable(p, rec);
            legacyRemote.transact(txn, p, r, 0);
            r.readException();
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private boolean callLegacyRecordBool(int txn, HistoryRecordData rec) throws RemoteException {
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESC_LEGACY_SVC);
            HistoryRecordData.writeNullable(p, rec);
            legacyRemote.transact(txn, p, r, 0);
            r.readException();
            return r.readInt() != 0;
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    private void cacheRecord(HistoryRecordData rec) {
        if (rec == null || rec.key == null) {
            return;
        }
        if (recordCache.size() >= MAX_CACHE_ENTRIES) {
            recordCache.clear();
        }
        recordCache.put(rec.key, rec);
    }

    private void cacheRecords(List<HistoryRecordData> recs, boolean replace) {
        if (replace) {
            recordCache.clear();
        }
        if (recs == null) {
            return;
        }
        for (HistoryRecordData rec : recs) {
            cacheRecord(rec);
        }
    }

    private void evictRecords(List<HistoryRecordData> recs) {
        if (recs == null) {
            return;
        }
        for (HistoryRecordData rec : recs) {
            if (rec != null && rec.key != null) {
                recordCache.remove(rec.key);
            }
        }
    }

    private void deliverIntent(IBinder target, String descriptor, Intent intent) throws RemoteException {
        if (target == null || intent == null) {
            return;
        }
        intent.setExtrasClassLoader(itemBridge.getClassLoader());
        IInterface local = target.queryLocalInterface(descriptor);
        if (local != null) {
            try {
                Method m = local.getClass().getMethod("onReceive", Intent.class);
                m.setAccessible(true);
                m.invoke(local, intent);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "Direct local onReceive failed, falling back to Parcel: " + t);
            }
        }
        Parcel p = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            p.writeInterfaceToken(descriptor);
            p.writeInt(1);
            intent.writeToParcel(p, 0);
            target.transact(1, p, r, 0);
            r.readException();
        } finally {
            r.recycle();
            p.recycle();
        }
    }

    /**
     * Implements Watch 3 IHistoryNotificationCallback wire protocol and forwards
     * all 10 callback events into Watch 4's INotificationListener.onReceive(Intent).
     */
    private final class LegacyCallbackStub extends Binder {
        @Override
        public String getInterfaceDescriptor() {
            return DESC_LEGACY_CB;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(DESC_LEGACY_CB);
                return true;
            }
            IBinder listener = newListenerBinder;
            try {
                switch (code) {
                    case CB_ON_HISTORY_UPDATE: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        HistoryRecordData rec = HistoryRecordData.readNullable(data);
                        reply.writeNoException();
                        if (rec != null && listener != null) {
                            cacheRecord(rec);
                            Parcelable item = itemBridge.toNotificationItem(rec);
                            if (item != null) {
                                Intent i = new Intent(ACTION_UPDATE_HISTORY_NOTIFICATION);
                                i.putExtra(EXTRA_ITEM, item);
                                deliverIntent(listener, DESC_NEW_LISTENER, i);
                            }
                        }
                        return true;
                    }
                    case CB_ON_HISTORY_UPDATE_LIST: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        List<HistoryRecordData> recs = HistoryRecordData.readTypedList(data);
                        reply.writeNoException();
                        if (recs != null && listener != null) {
                            cacheRecords(recs, false);
                            ArrayList<Parcelable> items = itemBridge.toNotificationItemList(recs);
                            Intent i = new Intent(ACTION_UPDATE_HISTORY_NOTIFICATION_LIST);
                            i.putParcelableArrayListExtra(EXTRA_ITEM_LIST, items);
                            deliverIntent(listener, DESC_NEW_LISTENER, i);
                        }
                        return true;
                    }
                    case CB_ON_HISTORY_REMOVED: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        HistoryRecordData rec = HistoryRecordData.readNullable(data);
                        boolean byUser = data.readInt() != 0;
                        reply.writeNoException();
                        if (rec != null && listener != null) {
                            Parcelable item = itemBridge.toNotificationItem(rec);
                            if (rec.key != null) {
                                recordCache.remove(rec.key);
                            }
                            if (item != null) {
                                Intent i = new Intent(ACTION_REMOVE_HISTORY_NOTIFICATION);
                                i.putExtra(EXTRA_ITEM, item);
                                i.putExtra(EXTRA_BY_USER, byUser);
                                deliverIntent(listener, DESC_NEW_LISTENER, i);
                            }
                        }
                        return true;
                    }
                    case CB_ON_HISTORY_REMOVED_LIST: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        List<HistoryRecordData> recs = HistoryRecordData.readTypedList(data);
                        reply.writeNoException();
                        if (recs != null && listener != null) {
                            ArrayList<Parcelable> items = itemBridge.toNotificationItemList(recs);
                            evictRecords(recs);
                            Intent i = new Intent(ACTION_REMOVE_HISTORY_NOTIFICATIONS);
                            i.putParcelableArrayListExtra(EXTRA_ITEM_LIST, items);
                            deliverIntent(listener, DESC_NEW_LISTENER, i);
                        }
                        return true;
                    }
                    case CB_ON_HISTORY_REMOVED_ALL: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        reply.writeNoException();
                        recordCache.clear();
                        if (listener != null) {
                            deliverIntent(listener, DESC_NEW_LISTENER,
                                    new Intent(ACTION_REMOVE_ALL_HISTORY_NOTIFICATIONS));
                        }
                        return true;
                    }
                    case CB_ON_HISTORY_REMOVED_ALL_BALANCE: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        reply.writeNoException();
                        if (listener != null) {
                            deliverIntent(listener, DESC_NEW_LISTENER,
                                    new Intent(ACTION_REMOVE_ALL_HISTORY_NOTIFICATIONS_AS_BALANCE_CHANGE));
                        }
                        return true;
                    }
                    case CB_ON_HISTORY_UNREAD_CHANGED: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        boolean hasUnread = data.readInt() != 0;
                        reply.writeNoException();
                        if (listener != null) {
                            Intent i = new Intent(ACTION_UNREAD_HISTORY_NOTIFICATION);
                            i.putExtra(EXTRA_HISTORY_UNREAD, hasUnread);
                            deliverIntent(listener, DESC_NEW_LISTENER, i);
                        }
                        return true;
                    }
                    case CB_ON_NOTIFICATION_ICON_UPDATE: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        String key = data.readString();
                        Bitmap bmp = data.readInt() != 0 ? Bitmap.CREATOR.createFromParcel(data) : null;
                        reply.writeNoException();
                        if (listener != null && key != null && bmp != null) {
                            Intent i = new Intent(ACTION_UPDATE_ICON_HISTORY_NOTIFICATION);
                            i.putExtra(EXTRA_PICTURE_KEY, key);
                            i.putExtra(EXTRA_PICTURE_TYPE, PICTURE_TYPE_LARGE);
                            i.putExtra(EXTRA_PICTURE_BITMAP, bmp);
                            deliverIntent(listener, DESC_NEW_LISTENER, i);
                        }
                        return true;
                    }
                    case CB_ON_INDICATOR_CHANGE: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        String[] cats = data.createStringArray();
                        String[] pkgs = data.createStringArray();
                        Bitmap[] bmps = data.createTypedArray(Bitmap.CREATOR);
                        reply.writeNoException();
                        if (listener != null) {
                            Intent i = new Intent(ACTION_UPDATE_INDICATOR_NOTIFICATION);
                            i.putExtra(EXTRA_CATEGORY_ARRAY, cats != null ? cats : new String[0]);
                            i.putExtra(EXTRA_PACKAGE_ARRAY, pkgs != null ? pkgs : new String[0]);
                            i.putExtra(EXTRA_BITMAP_ARRAY, (Parcelable[]) (bmps != null ? bmps : new Bitmap[0]));
                            deliverIntent(listener, DESC_NEW_LISTENER, i);
                        }
                        return true;
                    }
                    case CB_ON_TOLD_WILL_BE_REMOVED: {
                        data.enforceInterface(DESC_LEGACY_CB);
                        String key = data.readString();
                        reply.writeNoException();
                        if (listener != null) {
                            Intent i = new Intent(ACTION_TELL_NOTIFICATION_WILL_BE_REMOVED);
                            i.putExtra(EXTRA_NOTIFICATION_KEY, key);
                            deliverIntent(listener, DESC_NEW_LISTENER, i);
                        }
                        return true;
                    }
                    default:
                        return super.onTransact(code, data, reply, flags);
                }
            } catch (Throwable t) {
                Log.e(TAG, "Callback bridge error on txn " + code, t);
                return true;
            }
        }
    }
}
