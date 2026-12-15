#!/system/bin/sh
# Installs verified Vector v2.2 runtime files and activate.sh onto OWW211 A.142.
# Keeps on-disk /data/adb/modules permanently empty for TapRoot 0.2 compatibility.
set -eu

fail() { printf '%s\n' "$1" >&2; exit 1; }
[ "$(id -u)" = 0 ] || fail '请为 NextOPPO Watch 授予 Root'
[ "$(getprop ro.product.model)" = OWW211 ] &&
    [ "$(getprop ro.build.display.id)" = OWW211_11_A.142 ] &&
    [ "$(getprop ro.product.cpu.abi)" = armeabi-v7a ] &&
    [ "$(uname -r)" = 5.4.134-perf-00522-gb29f81177a79 ] ||
    fail '设备或固件校验未通过'
[ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ] ||
    fail '未进入系统挂载视图，部署尚未开始'

stage=${1:-}
case "$stage" in
    /data/user/0/io.github.nextoppowatch.app/cache/*|/data/data/io.github.nextoppowatch.app/cache/*) ;;
    *) fail '暂存路径无效' ;;
esac
case "$stage" in *..*|*//*) fail '暂存路径无效' ;; esac
[ -d "$stage" ] && [ ! -L "$stage" ] || fail '暂存目录不存在'

[ "$(/debug_ramdisk/magisk -V 2>/dev/null || true)" = 30700 ] ||
    fail '当前部署流程适配 MagiskSU 30.7'
clean_liblog_sha=5571428d6e2999b627bb25d4db9637a391598e366b535ac19e151193995168ec
stub_sha=f0230e0864be255d963befa929ae1c0bb85c4df3e3578bb6cecc3049b6881eb0
magisk_apk_sha=e0d32d2123532860f97123d927b1bb86c4e08e6fd8a48bfc6b5bee0afae9ebd5
script_sha=85b19514d4f7834a86bec2f4f3fe15af2ffe42658d75d6c5ccd2c9e80a3e9b44

[ -f /debug_ramdisk/cleanlibs/liblog.so ] &&
    [ "$(sha256sum /debug_ramdisk/cleanlibs/liblog.so | cut -d ' ' -f 1)" = "$clean_liblog_sha" ] ||
    fail '缺少干净 liblog.so，请先重新激活 Root'

if pidof vectord >/dev/null 2>&1; then
    fail 'Vector 正在运行，请冷重启进入安全 Root 后再重新部署'
fi
for pid in $(pidof zygote 2>/dev/null || true); do
    if grep -q 'libzygisk\.so' "/proc/$pid/maps" 2>/dev/null; then
        fail 'Zygisk 已注入，请冷重启进入安全 Root 后再重新部署'
    fi
done

if grep -q ' /data/adb/modules ' /proc/1/mountinfo; then
    fail '/data/adb/modules 已有挂载，请冷重启进入安全 Root 后再部署'
fi
if [ -e /data/adb/modules ] && [ -n "$(ls -A /data/adb/modules 2>/dev/null)" ]; then
    fail '磁盘 /data/adb/modules 非空，已停止部署'
fi

[ -f "$stage/activate.sh" ] && [ ! -L "$stage/activate.sh" ] || fail '暂存 activate.sh 缺失'
[ -f "$stage/stub.apk" ] && [ ! -L "$stage/stub.apk" ] || fail '暂存 stub.apk 缺失'
[ -f "$stage/magisk.apk" ] && [ ! -L "$stage/magisk.apk" ] || fail '暂存 Magisk 安装包缺失'
[ -d "$stage/zygisk_vector" ] && [ ! -L "$stage/zygisk_vector" ] || fail '暂存 Vector 目录缺失'
[ -f "$stage/zygisk_vector/zygisk/armeabi-v7a.so" ] &&
    [ -f "$stage/zygisk_vector/sepolicy.rule" ] &&
    [ -f "$stage/zygisk_vector/manager.apk" ] || fail '暂存 Vector 模块文件不完整'
[ "$(sha256sum "$stage/activate.sh" | cut -d ' ' -f 1)" = "$script_sha" ] || fail 'activate.sh 校验失败'
[ "$(sha256sum "$stage/stub.apk" | cut -d ' ' -f 1)" = "$stub_sha" ] || fail 'stub.apk 校验失败'
[ "$(sha256sum "$stage/magisk.apk" | cut -d ' ' -f 1)" = "$magisk_apk_sha" ] || fail 'Magisk 30.7 安装包校验失败'

umask 022
mkdir -p /data/adb/oww-modules /data/adb/oww-vector /data/adb/lspd
chown 0:0 /data/adb/oww-modules /data/adb/oww-vector /data/adb/lspd
chmod 0755 /data/adb/oww-modules
chmod 0700 /data/adb/oww-vector /data/adb/lspd

cp "$stage/activate.sh" /data/adb/oww-vector/activate.sh.tmp
chown 0:0 /data/adb/oww-vector/activate.sh.tmp
chmod 0700 /data/adb/oww-vector/activate.sh.tmp
mv -f /data/adb/oww-vector/activate.sh.tmp /data/adb/oww-vector/activate.sh

cp "$stage/stub.apk" /data/adb/oww-vector/stub.apk.tmp
chown 0:0 /data/adb/oww-vector/stub.apk.tmp
chmod 0644 /data/adb/oww-vector/stub.apk.tmp
chcon u:object_r:system_file:s0 /data/adb/oww-vector/stub.apk.tmp
mv -f /data/adb/oww-vector/stub.apk.tmp /data/adb/oww-vector/stub.apk

mod=/data/adb/oww-modules/zygisk_vector
mod_new=/data/adb/oww-modules/zygisk_vector.new
mod_old=/data/adb/oww-modules/zygisk_vector.old
rm -rf "$mod_new" "$mod_old"
cp -R "$stage/zygisk_vector" "$mod_new"
chown -R 0:0 "$mod_new"
find "$mod_new" -type d -exec chmod 0755 {} +
find "$mod_new" -type f -exec chmod 0644 {} +
chcon -R u:object_r:system_file:s0 "$mod_new"
chmod 0744 "$mod_new/daemon" "$mod_new/cli"
if [ -d "$mod_new/bin" ]; then
    chown -R 0:2000 "$mod_new/bin"
    chmod 0755 "$mod_new/bin" "$mod_new/bin"/*
fi

if [ -d "$mod" ]; then
    mv "$mod" "$mod_old"
fi
mv "$mod_new" "$mod"
rm -rf "$mod_old"

[ "$(sha256sum /data/adb/oww-vector/activate.sh | cut -d ' ' -f 1)" = "$script_sha" ] || fail 'activate.sh 写入后校验失败'
[ "$(sha256sum /data/adb/oww-vector/stub.apk | cut -d ' ' -f 1)" = "$stub_sha" ] || fail 'stub.apk 写入后校验失败'
[ ! -e /data/adb/modules ] || [ -z "$(ls -A /data/adb/modules 2>/dev/null)" ] || fail '磁盘 /data/adb/modules 非空'

magisk_app_state=existing
cur_magisk_path=$(pm path --user 0 com.topjohnwu.magisk 2>/dev/null | sed -n '1s/^package://p' || true)
need_magisk_install=0
if [ -z "$cur_magisk_path" ] || [ ! -f "$cur_magisk_path" ]; then
    need_magisk_install=1
else
    cur_magisk_sha=$(sha256sum "$cur_magisk_path" 2>/dev/null | cut -d ' ' -f 1 || true)
    if [ "$cur_magisk_sha" != "$magisk_apk_sha" ]; then
        need_magisk_install=1
    fi
fi
if [ "$need_magisk_install" = 1 ]; then
    magisk_size=$(wc -c < "$stage/magisk.apk" | tr -d ' \n')
    # Stream via anonymous pipe so system_server never receives an app_data_file FD under SELinux Enforcing.
    # shellcheck disable=SC2002
    magisk_out=$(cat "$stage/magisk.apk" 2>/dev/null | cmd package install -r --user 0 -S "$magisk_size" 2>&1 || true)
    case "$magisk_out" in
        *Success*) magisk_app_state=installed ;;
        *INSTALL_FAILED_VERSION_DOWNGRADE*) magisk_app_state=existing ;;
        *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
            fail '本机已有不同签名的 Magisk，请先卸载旧版 Magisk 后重新部署' ;;
        *) fail "Magisk 30.7 安装失败：$magisk_out" ;;
    esac
fi

manager_state=existing
if ! pm path --user 0 org.matrix.vector.manager >/dev/null 2>&1; then
    apk_size=$(wc -c < "$mod/manager.apk" | tr -d ' \n')
    # shellcheck disable=SC2002
    install_out=$(cat "$mod/manager.apk" 2>/dev/null | cmd package install -r --user 0 -S "$apk_size" 2>&1 || true)
    case "$install_out" in
        *Success*) manager_state=installed ;;
        *) fail "Vector 管理器安装失败：$install_out" ;;
    esac
fi

sync
printf 'NOW_VECTOR_DEPLOY=ok\nNOW_MAGISK_APP=%s\nNOW_VECTOR_MANAGER=%s\n' "$magisk_app_state" "$manager_state"
