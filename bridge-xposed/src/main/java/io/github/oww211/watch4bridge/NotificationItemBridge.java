package io.github.oww211.watch4bridge;

import android.app.Notification;
import android.os.Parcelable;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reflection bridge between Watch 3 HistoryRecordData and Watch 4 NotificationItem
 * loaded in the Launcher's actual ClassLoader.
 */
final class NotificationItemBridge {
    static final String CLASS_NOTIFICATION_ITEM =
            "com.heytap.wearable.systemui.notification.sdk.bean.NotificationItem";
    static final String CLASS_BUILDER = CLASS_NOTIFICATION_ITEM + "$Builder";

    private final ClassLoader classLoader;
    private final Class<?> itemClass;
    private final Constructor<?> builderCtor;
    private final Method mSetNotification;
    private final Method mSetCreateTime;
    private final Method mSetPostTime;
    private final Method mSetReplyFlag;
    private final Method mBuild;

    private final Method mGetId;
    private final Method mGetPackageName;
    private final Method mGetTag;
    private final Method mGetKey;
    private final Method mGetCreateTime;
    private final Method mGetPostTime;
    private final Method mGetItemCount;
    private final Method mGetReplyFlag;
    private final Method mGetNotification;
    private final Method mItemSetPostTime;

    NotificationItemBridge(ClassLoader cl) throws ReflectiveOperationException {
        this.classLoader = cl;
        this.itemClass = cl.loadClass(CLASS_NOTIFICATION_ITEM);
        Class<?> builderClass = cl.loadClass(CLASS_BUILDER);

        this.builderCtor = builderClass.getConstructor(String.class, String.class, String.class, int.class);
        this.mSetNotification = builderClass.getMethod("setNotification", Notification.class);
        this.mSetCreateTime = builderClass.getMethod("setCreateTime", long.class);
        this.mSetPostTime = builderClass.getMethod("setPostTime", long.class);
        this.mSetReplyFlag = builderClass.getMethod("setReplyFlag", int.class);
        this.mBuild = builderClass.getMethod("build");

        this.mGetId = itemClass.getMethod("getId");
        this.mGetPackageName = itemClass.getMethod("getPackageName");
        this.mGetTag = itemClass.getMethod("getTag");
        this.mGetKey = itemClass.getMethod("getKey");
        this.mGetCreateTime = itemClass.getMethod("getCreateTime");
        this.mGetPostTime = itemClass.getMethod("getPostTime");
        this.mGetItemCount = itemClass.getMethod("getItemCount");
        this.mGetReplyFlag = itemClass.getMethod("getReplyFlag");
        this.mGetNotification = itemClass.getMethod("getNotification");
        this.mItemSetPostTime = itemClass.getMethod("setPostTime", long.class);
    }

    ClassLoader getClassLoader() {
        return classLoader;
    }

    Notification notification(Object item) throws ReflectiveOperationException {
        return (Notification) mGetNotification.invoke(item);
    }

    String packageName(Object item) throws ReflectiveOperationException {
        return (String) mGetPackageName.invoke(item);
    }

    Parcelable toNotificationItem(HistoryRecordData rec) throws ReflectiveOperationException {
        if (rec == null) {
            return null;
        }
        String pkg = rec.pkgName != null ? rec.pkgName : "";
        String key = rec.key != null ? rec.key : (pkg + "|" + rec.id + "|" + (rec.tag != null ? rec.tag : ""));
        Object builder = builderCtor.newInstance(pkg, rec.tag, key, rec.id);
        if (rec.notification != null) {
            mSetNotification.invoke(builder, rec.notification);
        }
        if (rec.createTime > 0L) {
            mSetCreateTime.invoke(builder, rec.createTime);
        }
        mSetReplyFlag.invoke(builder, rec.replyFlag);
        Object item = mBuild.invoke(builder);
        long postTime = (Long) mGetPostTime.invoke(item);
        if (postTime <= 0L && rec.createTime > 0L) {
            mItemSetPostTime.invoke(item, rec.createTime);
        }
        return (Parcelable) item;
    }

    ArrayList<Parcelable> toNotificationItemList(List<HistoryRecordData> records) throws ReflectiveOperationException {
        ArrayList<Parcelable> out = new ArrayList<>();
        if (records == null) {
            return out;
        }
        for (HistoryRecordData rec : records) {
            if (rec != null) {
                Parcelable item = toNotificationItem(rec);
                if (item != null) {
                    out.add(item);
                }
            }
        }
        return out;
    }

    HistoryRecordData toHistoryRecord(Parcelable item, Map<String, HistoryRecordData> cache)
            throws ReflectiveOperationException {
        if (item == null) {
            return null;
        }
        String key = (String) mGetKey.invoke(item);
        if (key != null && cache != null) {
            HistoryRecordData cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        HistoryRecordData rec = new HistoryRecordData();
        rec.id = (Integer) mGetId.invoke(item);
        rec.pkgName = packageName(item);
        rec.tag = (String) mGetTag.invoke(item);
        rec.key = key;
        long ct = (Long) mGetCreateTime.invoke(item);
        long pt = (Long) mGetPostTime.invoke(item);
        rec.createTime = ct > 0L ? ct : pt;
        rec.count = Math.max(1, (Integer) mGetItemCount.invoke(item));
        rec.replyFlag = (Integer) mGetReplyFlag.invoke(item);
        rec.notification = notification(item);
        return rec;
    }
}
