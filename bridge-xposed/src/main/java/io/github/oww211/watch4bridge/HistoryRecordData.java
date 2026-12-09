package io.github.oww211.watch4bridge;

import android.app.Notification;
import android.os.Parcel;
import java.util.ArrayList;
import java.util.List;

/**
 * Exact wire-format mirror of Watch 3 Pro (OWW211 A.142)
 * com.heytap.wearable.systemui.notification.sdk.aidl.HistoryRecord.
 */
final class HistoryRecordData {
    int id;
    String pkgName;
    String tag;
    String key;
    long createTime;
    int count;
    int replyFlag;
    Notification notification;

    HistoryRecordData() {
    }

    static HistoryRecordData readFromParcel(Parcel parcel) {
        HistoryRecordData r = new HistoryRecordData();
        r.id = parcel.readInt();
        r.pkgName = parcel.readString();
        r.tag = parcel.readString();
        r.key = parcel.readString();
        r.createTime = parcel.readLong();
        r.count = parcel.readInt();
        r.replyFlag = parcel.readInt();
        r.notification = parcel.readParcelable(Notification.class.getClassLoader());
        return r;
    }

    void writeToParcel(Parcel parcel) {
        parcel.writeInt(id);
        parcel.writeString(pkgName);
        parcel.writeString(tag);
        parcel.writeString(key);
        parcel.writeLong(createTime);
        parcel.writeInt(count);
        parcel.writeInt(replyFlag);
        parcel.writeParcelable(notification, 0);
    }

    static HistoryRecordData readNullable(Parcel parcel) {
        return parcel.readInt() != 0 ? readFromParcel(parcel) : null;
    }

    static void writeNullable(Parcel parcel, HistoryRecordData record) {
        if (record != null) {
            parcel.writeInt(1);
            record.writeToParcel(parcel);
        } else {
            parcel.writeInt(0);
        }
    }

    static List<HistoryRecordData> readTypedList(Parcel parcel) {
        int n = parcel.readInt();
        if (n < 0) {
            return null;
        }
        ArrayList<HistoryRecordData> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (parcel.readInt() != 0) {
                list.add(readFromParcel(parcel));
            } else {
                list.add(null);
            }
        }
        return list;
    }

    static void writeTypedList(Parcel parcel, List<HistoryRecordData> list) {
        if (list == null) {
            parcel.writeInt(-1);
            return;
        }
        parcel.writeInt(list.size());
        for (HistoryRecordData item : list) {
            writeNullable(parcel, item);
        }
    }
}
