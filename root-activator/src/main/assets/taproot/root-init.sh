#!/system/bin/sh
# Fixed MagiskSU-only initialization. No boot image writes or framework restart.
set -eu
umask 022
P=$1
APP_UID=${2:-}
[ "$(id -u)" = 0 ]
[ "$(getprop ro.product.model)" = OWW211 ]
[ "$(getprop ro.build.display.id)" = OWW211_11_A.142 ]
[ "$(uname -r)" = 5.4.134-perf-00522-gb29f81177a79 ]
[ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ]
if [ -n "$APP_UID" ]; then
  case "$APP_UID" in
    *[!0-9]*) echo 'Invalid app UID' >&2; exit 1 ;;
  esac
  [ "$APP_UID" -ge 10000 ] && [ "$APP_UID" -lt 20000 ]
fi
M=/debug_ramdisk
[ ! -d "$M/cleanlibs" ] || export LD_LIBRARY_PATH="$M/cleanlibs"
grant_app_uid() {
  if [ -n "$APP_UID" ]; then
    "$M/magisk" --sqlite "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES (${APP_UID},2,0,0,0);"
  fi
}
if [ -x "$M/magisk" ] && [ "$(timeout 3 "$M/magisk" -V 2>/dev/null)" = 30700 ]; then
  grant_app_uid
  echo 'MagiskSU 30.7 already running; retained existing environment.'
  exit 0
fi
if pidof magiskd; then echo 'Another daemon is running' >&2; exit 1; fi
[ -d "$M" ] && [ ! -L "$M" ]
[ -z "$(ls -A "$M")" ]
if grep -q ' /debug_ramdisk ' /proc/mounts; then echo 'Runtime directory occupied' >&2; exit 1; fi
if grep -q ' /system/xbin ' /proc/mounts; then echo 'xbin already overlaid' >&2; exit 1; fi
[ "$(ls -A /system/xbin)" = dhdutil ]
[ "$(sha256sum /system/xbin/dhdutil | cut -d ' ' -f 1)" = 0066df0cbcc7887b30389cf8754448eb81186ad415596960a26693ffd1f747e0 ]
for d in /data/adb/modules /data/adb/modules_update /data/adb/post-fs-data.d /data/adb/service.d; do
  [ ! -e "$d" ] || [ -z "$(ls -A "$d")" ]
done
for d in /cache/data_adb /data/magisk /data/user_de/0/com.topjohnwu.magisk/install; do [ ! -e "$d" ]; done
cd "$P"
sha256sum -c assets.sha256
# shellcheck source=/dev/null
. "$P/runtime-env.sh"
mkdir -p /data/adb/magisk
chmod 700 /data/adb /data/adb/magisk
for f in magisk magiskpolicy magiskinit magiskboot busybox; do
  if [ -e "/data/adb/magisk/$f" ]; then
    [ "$(sha256sum "/data/adb/magisk/$f" | cut -d ' ' -f 1)" = "$(sha256sum "$P/bin/$f" | cut -d ' ' -f 1)" ]
  else cp "$P/bin/$f" "/data/adb/magisk/$f"; fi
done
for f in app_functions.sh util_functions.sh boot_patch.sh module_installer.sh; do
  if [ -e "/data/adb/magisk/$f" ]; then
    [ "$(sha256sum "/data/adb/magisk/$f" | cut -d ' ' -f 1)" = "$(sha256sum "$P/scripts/$f" | cut -d ' ' -f 1)" ]
  else cp "$P/scripts/$f" "/data/adb/magisk/$f"; fi
done
chmod 755 /data/adb/magisk/*
mkdir -p "$P/backups"
cat /sys/fs/selinux/policy > "$P/backups/policy-before.bin"
cat /proc/self/mountinfo > "$P/backups/mountinfo-before.txt"
if [ -e /data/adb/magisk.db ]; then cp -p /data/adb/magisk.db "$P/backups/magisk-before.db"; fi
mount -t tmpfs -o mode=0755,size=32m oww_taproot30700 "$M"
mkdir -p "$M/.magisk/device" "$M/cleanlibs"
chmod 755 "$M/.magisk" "$M/.magisk/device" "$M/cleanlibs"
printf 'OWW211 NextOPPO 0.3\n' > "$M/.magisk/oww-taproot"
touch "$M/.magisk/config"
cp "$P/bin/magisk" "$M/magisk"
cp "$P/bin/magiskpolicy" "$M/magiskpolicy"
cp "$P/clean/liblog.so" "$M/cleanlibs/liblog.so"
cp "$P/assets/stub.apk" "$M/stub.apk"
chmod 755 "$M/magisk" "$M/magiskpolicy"
chmod 644 "$M/cleanlibs/liblog.so"
ln -s ./magisk "$M/su"
ln -s ./magisk "$M/resetprop"
ln -s ./magiskpolicy "$M/supolicy"
chcon u:object_r:system_file:s0 "$M/magisk" "$M/magiskpolicy" "$M/cleanlibs" "$M/cleanlibs/liblog.so"
timeout 15 "$M/magiskpolicy" --live --magisk
export LD_LIBRARY_PATH=$M/cleanlibs
# Prevent the manager from querying a new daemon before its trust certificate loads.
runcon u:r:magisk:s0 /system/bin/cmd activity force-stop com.topjohnwu.magisk || true
timeout 15 "$M/magisk" --daemon
[ "$("$M/magisk" -V)" = 30700 ]
"$M/magisk" --sqlite "INSERT OR REPLACE INTO settings (key,value) VALUES ('bootloop',2),('zygisk',0),('denylist',0);"
timeout 20 "$M/magisk" --post-fs-data
[ ! -e "$M/stub.apk" ]
grant_app_uid
mkdir "$M/xbin"
cp -p /system/xbin/dhdutil "$M/xbin/dhdutil"
chown 0:2000 "$M/xbin"
chmod 751 "$M/xbin"
chcon u:object_r:system_file:s0 "$M/xbin" "$M/xbin/dhdutil"
ln -s "$M/magisk" "$M/xbin/su"
ln -s "$M/magisk" "$M/xbin/magisk"
ln -s "$M/magisk" "$M/xbin/resetprop"
mount -o bind "$M/xbin" /system/xbin
[ "$(sha256sum /system/xbin/dhdutil | cut -d ' ' -f 1)" = 0066df0cbcc7887b30389cf8754448eb81186ad415596960a26693ffd1f747e0 ]
[ "$("$M/magisk" -V)" = 30700 ]
"$M/su" -c 'id; getenforce'
echo 'MagiskSU 30.7 ready; modules and Zygisk remain disabled.'
