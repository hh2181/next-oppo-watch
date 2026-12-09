package io.github.oww211.watch4bridge;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Watch 4 Pro Launcher <-> Watch 3 Pro Apollo4 MCU Control Center (classId = 28) protocol bridge.
 *
 * Watch 3 Pro Apollo4 MCU firmware (mcu_OWW211_X21W17_C.01) hard-limits Control Center UI to:
 *  - btn_num <= 14 (0x20eb96: CMP r0, #14; BHI hardcoded_fallback)
 *  - btn_id  <= 13 (0x20ec58: CMP r0, #14; BHS skip)
 *  - Page 1 = pos 0..8 (3x3 grid), Page 2 = fixed Volume slider (id=10) + pos 9..btn_num-1 skipping id=10
 *
 * Per user preference, MCU Control Center always retains stock Watch 3 Pro default layout
 * (adapting only to live eSIM id=1 and FindPhone id=4 presence) instead of following Watch 4 Pro's
 * Android layout/edit order, while keeping live toggle states and MCU tap actions working cleanly
 * (including id=5 DND/Sleep <-> Watch 4 id=15 DndModeTile, and synthesized id=6 VibrateTile).
 */
final class StatusBarMcuBridge {
    static final int CLASS_STATUS_BAR = 28;
    static final int MSG_HOST_STATUS_UPDATE_REQ = 1;
    static final int MSG_MCU_STATUS_UPDATE_RESP = 3;
    static final int MSG_MCU_STATUS_UPDATE_REQ = 4;
    static final int MSG_HOST_STATUS_SYNC_REQ = 5;
    static final int MSG_HOST_STATUS_SYNC_RESP = 6;
    static final int MSG_MCU_GET_ANDROID_STATUS_RESP = 7;
    static final int MSG_MCU_GET_ANDROID_STATUS_REQ = 8;
    static final int MSG_HOST_STATUS_SETTING_REQ = 41;
    static final int MSG_MCU_STATUS_SETTING_REQ = 44;
    static final int MSG_HOST_GET_MCU_SETTING_REQ = 45;
    static final int MSG_HOST_GET_MCU_SETTING_RESP = 46;

    static final int ID_WIFI = 0;
    static final int ID_MOBILE_ESIM = 1;
    static final int ID_BRIGHTNESS = 2;
    static final int ID_RINGER = 3;
    static final int ID_FIND_PHONE = 4;
    static final int ID_3PRO_DND = 5;
    static final int ID_3PRO_VIBRATE = 6;
    static final int ID_AIRPLANE = 7;
    static final int ID_WATER = 8;
    static final int ID_BLUETOOTH = 9;
    static final int ID_VOLUME = 10;
    static final int ID_MODE_EXCHANGE = 11;
    static final int ID_NFC = 12;
    static final int ID_SETTING = 13;
    static final int ID_4PRO_EDIT = 14;
    static final int ID_4PRO_DND = 15;
    static final int ID_4PRO_FLASHLIGHT = 16;

    static final int STATUS_CLOSE = 0;
    static final int STATUS_OPEN = 1;
    static final int STATUS_CLOSE_DISABLE = 2;

    /**
     * Exact stock Watch 3 Pro normal-tile default order (from 3 Pro m5/h.java + i5/b.java).
     * Dynamic tiles: ID_MOBILE_ESIM (1) after Wifi (0), ID_FIND_PHONE (4) after Bluetooth (9).
     * Volume slider (10) is always placed at index 9 (start of Page 2).
     */
    private static final int[] STOCK_3PRO_NORMAL_ORDER = {
        ID_WIFI,
        ID_MOBILE_ESIM,
        ID_MODE_EXCHANGE,
        ID_BRIGHTNESS,
        ID_AIRPLANE,
        ID_3PRO_DND,
        ID_RINGER,
        ID_BLUETOOTH,
        ID_FIND_PHONE,
        ID_WATER,
        ID_3PRO_VIBRATE,
        ID_NFC,
        ID_SETTING
    };

    private StatusBarMcuBridge() {
    }

    static final class StatusItem {
        int id;
        int status;
        long data;
        int pos;
        int ret;

        StatusItem() {
        }

        StatusItem(int id, int status, long data, int pos, int ret) {
            this.id = id;
            this.status = status;
            this.data = data;
            this.pos = pos;
            this.ret = ret;
        }
    }

    static final class SyncMessage {
        final List<StatusItem> items = new ArrayList<>();
        int ret;
    }

    static final class SettingMessage {
        int id;
        int enable;
        int extend;
    }

    static final class SyncRewriteResult {
        final byte[] payload;
        final List<Integer> ids;
        final Map<Integer, Integer> posById;
        final boolean hasEsim;
        final boolean hasFindPhone;
        final boolean dndOn;

        SyncRewriteResult(byte[] payload, List<Integer> ids, Map<Integer, Integer> posById,
                boolean hasEsim, boolean hasFindPhone, boolean dndOn) {
            this.payload = payload;
            this.ids = ids;
            this.posById = posById;
            this.hasEsim = hasEsim;
            this.hasFindPhone = hasFindPhone;
            this.dndOn = dndOn;
        }
    }

    static int computeVibrateStatus(boolean dndOn, boolean vibrateOn) {
        if (dndOn) {
            return STATUS_CLOSE_DISABLE;
        }
        return vibrateOn ? STATUS_OPEN : STATUS_CLOSE;
    }

    /**
     * Rewrites Watch 4 Pro's 28/5 (StatusBarButtonSync) into stock Watch 3 Pro default layout
     * (12..14 tiles, IDs strictly in 0..13, Volume id=10 at pos=9, contiguous pos 0..n-1).
     */
    static SyncRewriteResult rewriteSyncButtons(byte[] watch4Payload, boolean vibrateOn) {
        SyncMessage src = decodeSync(watch4Payload);
        Map<Integer, StatusItem> byId = new HashMap<>();
        for (StatusItem it : src.items) {
            byId.put(it.id, it);
        }

        boolean hasEsim = byId.containsKey(ID_MOBILE_ESIM);
        boolean hasFindPhone = byId.containsKey(ID_FIND_PHONE);

        // In Watch 3 Pro A.142, disturb_mode (MCU id=5) is driven by Watch 4 Pro DndModeTile (id=15).
        StatusItem dndSrc = byId.get(ID_4PRO_DND);
        if (dndSrc == null) {
            dndSrc = byId.get(ID_3PRO_DND);
        }
        boolean dndOn = dndSrc != null && dndSrc.status == STATUS_OPEN;

        List<StatusItem> normal = new ArrayList<>(13);
        for (int targetId : STOCK_3PRO_NORMAL_ORDER) {
            if (targetId == ID_MOBILE_ESIM && !hasEsim) {
                continue;
            }
            if (targetId == ID_FIND_PHONE && !hasFindPhone) {
                continue;
            }
            if (targetId == ID_3PRO_DND) {
                int st = dndSrc != null ? dndSrc.status : STATUS_CLOSE;
                long dt = dndSrc != null ? dndSrc.data : 0L;
                normal.add(new StatusItem(ID_3PRO_DND, st, dt, 0, 0));
            } else if (targetId == ID_3PRO_VIBRATE) {
                int st = computeVibrateStatus(dndOn, vibrateOn);
                normal.add(new StatusItem(ID_3PRO_VIBRATE, st, 0L, 0, 0));
            } else {
                StatusItem s = byId.get(targetId);
                int st = s != null ? s.status : STATUS_CLOSE;
                long dt = s != null ? s.data : 0L;
                normal.add(new StatusItem(targetId, st, dt, 0, 0));
            }
        }

        // Insert Volume slider (id=10) at index 9 (first slot of Page 2 on Watch 3 Pro square UI).
        StatusItem volSrc = byId.get(ID_VOLUME);
        StatusItem volItem = new StatusItem(
                ID_VOLUME,
                volSrc != null ? volSrc.status : STATUS_CLOSE,
                volSrc != null ? volSrc.data : 0L,
                0,
                0);
        int volInsertIdx = Math.min(9, normal.size());
        normal.add(volInsertIdx, volItem);

        List<Integer> ids = new ArrayList<>(normal.size());
        Map<Integer, Integer> posById = new HashMap<>(normal.size() * 2);
        for (int i = 0; i < normal.size(); i++) {
            StatusItem item = normal.get(i);
            item.pos = i;
            ids.add(item.id);
            posById.put(item.id, i);
        }

        byte[] outBytes = encodeSync(normal, src.ret);
        return new SyncRewriteResult(outBytes, ids, posById, hasEsim, hasFindPhone, dndOn);
    }

    /**
     * Maps outgoing Watch 4 Pro tile ID -> Watch 3 Pro MCU tile ID, or -1 if unsupported/dropped.
     */
    static int mapOutgoingTileId(int watch4Id) {
        if (watch4Id == ID_4PRO_DND) {
            return ID_3PRO_DND;
        }
        if (watch4Id == ID_3PRO_DND || watch4Id == ID_4PRO_EDIT || watch4Id == ID_4PRO_FLASHLIGHT) {
            return -1;
        }
        if (watch4Id < 0 || watch4Id > ID_SETTING) {
            return -1;
        }
        return watch4Id;
    }

    /**
     * Rewrites outgoing StatusBarStatus (msgId 1, 3, or 7).
     * Returns null if the message should be suppressed (Watch 4-only or broken SleepModeTile id=5).
     */
    static byte[] rewriteOutgoingStatus(int msgId, byte[] raw, Map<Integer, Integer> posById) {
        StatusItem st = decodeStatus(raw);
        int mappedId = mapOutgoingTileId(st.id);
        if (mappedId < 0) {
            return null;
        }
        boolean changed = (mappedId != st.id);
        st.id = mappedId;
        if (msgId == MSG_MCU_GET_ANDROID_STATUS_RESP && posById != null) {
            Integer cachedPos = posById.get(mappedId);
            if (cachedPos != null && cachedPos != st.pos) {
                st.pos = cachedPos;
                changed = true;
            }
        }
        return changed ? encodeStatus(st) : raw;
    }

    /**
     * Rewrites outgoing StatusBarSetting (msgId 41 or 45).
     * Returns null if the message should be suppressed.
     */
    static byte[] rewriteOutgoingSetting(byte[] raw) {
        SettingMessage msg = decodeSetting(raw);
        int mappedId = mapOutgoingTileId(msg.id);
        if (mappedId < 0) {
            return null;
        }
        if (mappedId == msg.id) {
            return raw;
        }
        msg.id = mappedId;
        return encodeSetting(msg);
    }

    // ---- Minimal proto3 wire codec (matches StatusBarProto GeneratedMessageLite schema) ----

    static SyncMessage decodeSync(byte[] buf) {
        SyncMessage res = new SyncMessage();
        if (buf == null || buf.length == 0) {
            return res;
        }
        int[] off = new int[]{0};
        while (off[0] < buf.length) {
            long tag = readVarint(buf, off);
            if (tag < 0) {
                break;
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7L);
            if (field == 1 && wire == 2) {
                int len = (int) readVarint(buf, off);
                if (len < 0 || off[0] + len > buf.length) {
                    break;
                }
                byte[] sub = new byte[len];
                System.arraycopy(buf, off[0], sub, 0, len);
                off[0] += len;
                res.items.add(decodeStatus(sub));
            } else if (field == 2 && wire == 0) {
                res.ret = (int) readVarint(buf, off);
            } else if (!skipField(buf, off, wire)) {
                break;
            }
        }
        return res;
    }

    static byte[] encodeSync(List<StatusItem> items, int ret) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(items.size() * 14 + 8);
        for (StatusItem it : items) {
            byte[] sub = encodeStatus(it);
            writeVarint(out, (1 << 3) | 2);
            writeVarint(out, sub.length);
            out.write(sub, 0, sub.length);
        }
        if (ret != 0) {
            writeVarint(out, (2 << 3) | 0);
            writeVarint(out, ret & 0xFFFFFFFFL);
        }
        return out.toByteArray();
    }

    static StatusItem decodeStatus(byte[] buf) {
        StatusItem st = new StatusItem();
        if (buf == null || buf.length == 0) {
            return st;
        }
        int[] off = new int[]{0};
        while (off[0] < buf.length) {
            long tag = readVarint(buf, off);
            if (tag < 0) {
                break;
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7L);
            if (wire == 0) {
                long val = readVarint(buf, off);
                if (field == 1) {
                    st.id = (int) val;
                } else if (field == 2) {
                    st.status = (int) val;
                } else if (field == 3) {
                    st.data = val;
                } else if (field == 4) {
                    st.pos = (int) val;
                } else if (field == 5) {
                    st.ret = (int) val;
                }
            } else if (!skipField(buf, off, wire)) {
                break;
            }
        }
        return st;
    }

    static byte[] encodeStatus(StatusItem st) {
        return encodeStatus(st.id, st.status, st.data, st.pos, st.ret);
    }

    static byte[] encodeStatus(int id, int status, long data, int pos, int ret) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(20);
        if (id != 0) {
            writeVarint(out, (1 << 3) | 0);
            writeVarint(out, id & 0xFFFFFFFFL);
        }
        if (status != 0) {
            writeVarint(out, (2 << 3) | 0);
            writeVarint(out, status & 0xFFFFFFFFL);
        }
        if (data != 0L) {
            writeVarint(out, (3 << 3) | 0);
            writeVarint(out, data);
        }
        if (pos != 0) {
            writeVarint(out, (4 << 3) | 0);
            writeVarint(out, pos & 0xFFFFFFFFL);
        }
        if (ret != 0) {
            writeVarint(out, (5 << 3) | 0);
            writeVarint(out, ret & 0xFFFFFFFFL);
        }
        return out.toByteArray();
    }

    static SettingMessage decodeSetting(byte[] buf) {
        SettingMessage msg = new SettingMessage();
        if (buf == null || buf.length == 0) {
            return msg;
        }
        int[] off = new int[]{0};
        while (off[0] < buf.length) {
            long tag = readVarint(buf, off);
            if (tag < 0) {
                break;
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7L);
            if (wire == 0) {
                int val = (int) readVarint(buf, off);
                if (field == 1) {
                    msg.id = val;
                } else if (field == 2) {
                    msg.enable = val;
                } else if (field == 3) {
                    msg.extend = val;
                }
            } else if (!skipField(buf, off, wire)) {
                break;
            }
        }
        return msg;
    }

    static byte[] encodeSetting(SettingMessage msg) {
        return encodeSetting(msg.id, msg.enable, msg.extend);
    }

    static byte[] encodeSetting(int id, int enable, int extend) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(12);
        if (id != 0) {
            writeVarint(out, (1 << 3) | 0);
            writeVarint(out, id & 0xFFFFFFFFL);
        }
        if (enable != 0) {
            writeVarint(out, (2 << 3) | 0);
            writeVarint(out, enable & 0xFFFFFFFFL);
        }
        if (extend != 0) {
            writeVarint(out, (3 << 3) | 0);
            writeVarint(out, extend & 0xFFFFFFFFL);
        }
        return out.toByteArray();
    }

    private static long readVarint(byte[] buf, int[] off) {
        long res = 0L;
        int shift = 0;
        while (off[0] < buf.length && shift < 64) {
            int b = buf[off[0]++] & 0xFF;
            res |= ((long) (b & 0x7F)) << shift;
            if ((b & 0x80) == 0) {
                return res;
            }
            shift += 7;
        }
        return -1L;
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while (true) {
            if ((v & ~0x7FL) == 0L) {
                out.write((int) v);
                return;
            }
            out.write(((int) v & 0x7F) | 0x80);
            v >>>= 7;
        }
    }

    private static boolean skipField(byte[] buf, int[] off, int wire) {
        switch (wire) {
            case 0:
                return readVarint(buf, off) >= 0;
            case 1:
                if (off[0] + 8 > buf.length) {
                    return false;
                }
                off[0] += 8;
                return true;
            case 2:
                int len = (int) readVarint(buf, off);
                if (len < 0 || off[0] + len > buf.length) {
                    return false;
                }
                off[0] += len;
                return true;
            case 5:
                if (off[0] + 4 > buf.length) {
                    return false;
                }
                off[0] += 4;
                return true;
            default:
                return false;
        }
    }
}
