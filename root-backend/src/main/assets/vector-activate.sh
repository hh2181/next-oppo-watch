#!/system/bin/sh
# Self-contained OWW211 (Android 11 / A.142) Zygisk + Vector activator.
# Stores persistent modules in /data/adb/oww-modules so on-disk /data/adb/modules
# remains permanently empty (100% compatible with TapRoot 0.2 cold-boot checks).
#
# Usage (as uid=0):
#   /data/adb/oww-vector/activate.sh                  # Full run: prepare + soft reboot + boot-complete
#   /data/adb/oww-vector/activate.sh --prepare-only   # Prepare mounts + magiskd + post-fs-data, STOP before zygote restart
#   /data/adb/oww-vector/activate.sh --soft-reboot-only # Trigger zygote restart + --service + --boot-complete after --prepare-only

set -eu
umask 022

MODE="${1:-full}"
OWW_MODS="/data/adb/oww-modules"
OWW_VEC="/data/adb/oww-vector"
MOD_MNT="/data/adb/modules"
LSPD_DIR="/data/adb/lspd"
MAGISK_TMP="/debug_ramdisk"
BB="$MAGISK_TMP/.magisk/busybox"
LOG_FILE="$OWW_VEC/last-activate.log"

CLEAN_LIBLOG_SHA="5571428d6e2999b627bb25d4db9637a391598e366b535ac19e151193995168ec"
STUB_SHA="f0230e0864be255d963befa929ae1c0bb85c4df3e3578bb6cecc3049b6881eb0"

log() {
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$1" | tee -a "$LOG_FILE"
}

mkdir -p "$OWW_VEC"
if [ "$MODE" != "--soft-reboot-only" ]; then
  : > "$LOG_FILE"
fi
chmod 600 "$LOG_FILE" 2>/dev/null || true

log "=== activate.sh mode=$MODE ==="

# 0. Strict device, root, namespace & asset assertions
[ "$(id -u)" = 0 ]
[ "$(getprop ro.product.model)" = "OWW211" ]
[ "$(getprop ro.build.display.id)" = "OWW211_11_A.142" ]
[ "$(uname -r)" = "5.4.134-perf-00522-gb29f81177a79" ]
[ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ]
[ -x "$MAGISK_TMP/magisk" ]
[ -x "$MAGISK_TMP/magiskpolicy" ]
[ -x "$BB/mount" ]
[ "$(sha256sum "$MAGISK_TMP/cleanlibs/liblog.so" | cut -d ' ' -f 1)" = "$CLEAN_LIBLOG_SHA" ]
[ "$(sha256sum "$OWW_VEC/stub.apk" | cut -d ' ' -f 1)" = "$STUB_SHA" ]
[ -f "$OWW_MODS/zygisk_vector/zygisk/armeabi-v7a.so" ]
[ -f "$OWW_MODS/zygisk_vector/sepolicy.rule" ]

do_prepare() {
  # 1. Ensure clean /system/lib/liblog.so bind-mount
  if ! grep -q ' /system/lib/liblog.so ' /proc/1/mountinfo; then
    cp "$MAGISK_TMP/cleanlibs/liblog.so" "$MAGISK_TMP/cleanlibs/liblog_sys.so"
    chown 0:0 "$MAGISK_TMP/cleanlibs/liblog_sys.so"
    chmod 0644 "$MAGISK_TMP/cleanlibs/liblog_sys.so"
    chcon u:object_r:system_lib_file:s0 "$MAGISK_TMP/cleanlibs/liblog_sys.so"
    mount -o bind "$MAGISK_TMP/cleanlibs/liblog_sys.so" /system/lib/liblog.so
    log "LIBLOG_BIND=MOUNTED_OK"
  else
    log "LIBLOG_BIND=ALREADY_MOUNTED"
  fi
  [ "$(sha256sum /system/lib/liblog.so | cut -d ' ' -f 1)" = "$CLEAN_LIBLOG_SHA" ]

  # 2. Bind-mount persistent /data/adb/oww-modules -> /data/adb/modules (leaving disk /data/adb/modules empty!)
  mkdir -p "$MOD_MNT"
  if grep -q " $MOD_MNT .*tmpfs " /proc/1/mountinfo; then
    log "ERROR: tmpfs still mounted on $MOD_MNT; unmount trial tmpfs first"
    exit 21
  fi
  if ! grep -q " /adb/oww-modules $MOD_MNT " /proc/1/mountinfo; then
    if [ -n "$(ls -A "$MOD_MNT" 2>/dev/null)" ]; then
      log "ERROR: on-disk $MOD_MNT is NOT empty; refusing to mask it"
      exit 22
    fi
    log "ON_DISK_MODULES_EMPTY=YES"
    mount -o bind "$OWW_MODS" "$MOD_MNT"
    log "MODULES_BIND=MOUNTED_OK"
  else
    log "MODULES_BIND=ALREADY_MOUNTED"
  fi

  # 3. Apply live SELinux policy rules for every enabled module in /data/adb/oww-modules
  for rule in "$OWW_MODS"/*/sepolicy.rule; do
    [ -f "$rule" ] || continue
    moddir="${rule%/*}"
    [ ! -e "$moddir/disable" ] || continue
    timeout 15 "$MAGISK_TMP/magiskpolicy" --live --apply "$rule"
    log "SEPOLICY_APPLIED=$rule"
  done

  # 4. Ensure persistent /data/adb/lspd and Vector bin SELinux contexts are valid after live policy load
  mkdir -p "$LSPD_DIR"
  chown 0:0 "$LSPD_DIR"
  chmod 0700 "$LSPD_DIR"
  chcon -R u:object_r:xposed_data:s0 "$LSPD_DIR"
  if [ -d "$OWW_MODS/zygisk_vector/bin" ]; then
    chown -R 0:2000 "$OWW_MODS/zygisk_vector/bin"
    chmod 0755 "$OWW_MODS/zygisk_vector/bin" "$OWW_MODS/zygisk_vector/bin"/*
    chcon -R u:object_r:xposed_file:s0 "$OWW_MODS/zygisk_vector/bin"
  fi
  log "CONTEXTS_OK=1"

  # 5. Stage official stub.apk + force-stop Magisk Manager before restarting magiskd
  cp "$OWW_VEC/stub.apk" "$MAGISK_TMP/stub.apk"
  chmod 0644 "$MAGISK_TMP/stub.apk"
  chcon u:object_r:system_file:s0 "$MAGISK_TMP/stub.apk"
  /system/bin/cmd activity force-stop com.topjohnwu.magisk || true

  # 6. Enable non-safe-mode + Zygisk in magisk.db
  "$MAGISK_TMP/magisk" --sqlite "INSERT OR REPLACE INTO settings (key,value) VALUES ('bootloop',0),('zygisk',1),('denylist',0);"

  # 7. Restart magiskd in-place
  OLD_MD=$(pidof magiskd || true)
  log "OLD_MAGISKD=$OLD_MD"
  "$MAGISK_TMP/magisk" --stop
  sleep 1
  if pidof magiskd >/dev/null 2>&1; then
    log "ERROR: magiskd still running after --stop"
    exit 23
  fi

  # 8. Mount private .magisk/worker tmpfs AFTER --stop (so --stop revert_unmount won't remove it)
  mkdir -p "$MAGISK_TMP/.magisk/worker"
  chmod 0755 "$MAGISK_TMP/.magisk/worker"
  cd /
  "$BB/mount" -t tmpfs -o mode=0755 magisk "$MAGISK_TMP/.magisk/worker"
  "$BB/mount" --make-private "$MAGISK_TMP/.magisk/worker"
  log "WORKER_MOUNT_OK=1"

  export LD_LIBRARY_PATH="$MAGISK_TMP/cleanlibs"
  timeout 15 "$MAGISK_TMP/magisk" --daemon
  NEW_MD=$(pidof magiskd || true)
  [ -n "$NEW_MD" ]
  log "NEW_MAGISKD=$NEW_MD VER=$("$MAGISK_TMP/magisk" -V)"

  # 9. Run post-fs-data (loads modules + mounts libzygisk.so + sets ro.dalvik.vm.native.bridge=libzygisk.so)
  timeout 25 "$MAGISK_TMP/magisk" --post-fs-data
  [ ! -e "$MAGISK_TMP/stub.apk" ]
  NB_AFTER=$(getprop ro.dalvik.vm.native.bridge)
  [ "$NB_AFTER" = "libzygisk.so" ]
  [ "$(sha256sum /system/lib/liblog.so | cut -d ' ' -f 1)" = "$CLEAN_LIBLOG_SHA" ]
  log "POST_FS_DATA_OK=1 STUB_CONSUMED=YES NB=$NB_AFTER LIBLOG=CLEAN"
}

do_soft_reboot() {
  [ "$(sha256sum /system/lib/liblog.so | cut -d ' ' -f 1)" = "$CLEAN_LIBLOG_SHA" ]
  grep -q " /adb/oww-modules $MOD_MNT " /proc/1/mountinfo
  [ "$(getprop ro.dalvik.vm.native.bridge)" = "libzygisk.so" ]

  OLD_ZYG=$(pidof zygote || true)
  log "SOFT_REBOOT_START OLD_ZYGOTE=$OLD_ZYG"
  sync
  setprop ctl.restart zygote

  # Wait for new zygote, then immediately trigger late_start (--service -> vectord)
  i=0
  NEW_ZYG=""
  while [ "$i" -lt 20 ]; do
    sleep 1
    CUR=$(pidof zygote || true)
    if [ -n "$CUR" ] && [ "$CUR" != "$OLD_ZYG" ]; then
      NEW_ZYG="$CUR"
      break
    fi
    i=$((i + 1))
  done
  if [ -z "$NEW_ZYG" ]; then
    log "ERROR: new zygote did not appear within 20s"
    exit 31
  fi
  log "NEW_ZYGOTE=$NEW_ZYG triggering --service"
  timeout 15 "$MAGISK_TMP/magisk" --service

  # Wait for core framework services
  j=0
  READY=0
  while [ "$j" -lt 35 ]; do
    sleep 2
    SS=$(pidof system_server || true)
    LN=$(pidof com.heytap.wearable.launcher || true)
    SU=$(pidof com.heytap.wearable.systemui || true)
    ML=$(pidof com.heytap.wearable.mculinkservice || true)
    BT=$(pidof com.android.bluetooth || true)
    if [ -n "$SS" ] && [ -n "$LN" ] && [ -n "$SU" ] && [ -n "$ML" ] && [ -n "$BT" ]; then
      READY=1
      break
    fi
    j=$((j + 1))
  done
  log "FRAMEWORK_READY=$READY ss=${SS:-} launcher=${LN:-} mcu=${ML:-} bt=${BT:-}"

  sleep 3
  timeout 20 "$MAGISK_TMP/magisk" --boot-complete
  sleep 2
  VD=$(pidof vectord || true)
  NB_FINAL=$(getprop ro.dalvik.vm.native.bridge)
  log "ACTIVATE_DONE=1 READY=$READY VECTORD=${VD:-none} NB_FINAL=$NB_FINAL"
}

case "$MODE" in
  --prepare-only)
    do_prepare
    log "PREPARE_ONLY_OK=1"
    ;;
  --soft-reboot-only)
    do_soft_reboot
    ;;
  full)
    do_prepare
    do_soft_reboot
    ;;
  *)
    echo "Unknown mode: $MODE" >&2
    exit 2
    ;;
esac
