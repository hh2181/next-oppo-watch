#!/system/bin/sh
# Uses only the existing Root-owned activation script on a supported watch.
set -eu

fail() { printf '%s\n' "$1" >&2; exit 1; }
[ "$(id -u)" = 0 ] || fail '请为 NextOPPO Watch 授予 Root'
[ "$(getprop ro.product.model)" = OWW211 ] &&
    [ "$(getprop ro.build.display.id)" = OWW211_11_A.142 ] &&
    [ "$(getprop ro.product.cpu.abi)" = armeabi-v7a ] &&
    [ "$(uname -r)" = 5.4.134-perf-00522-gb29f81177a79 ] ||
    fail '设备或固件校验未通过'

script=/data/adb/oww-vector/activate.sh
script_sha=85b19514d4f7834a86bec2f4f3fe15af2ffe42658d75d6c5ccd2c9e80a3e9b44
state=/data/adb/nextoppowatch/vector
boot=$(cat /proc/sys/kernel/random/boot_id)
case "$boot" in ''|*[!0-9a-f-]*) fail '无法确认本次开机标识' ;; esac
job="$state/$boot"

magisk_version() {
    /debug_ramdisk/magisk -V 2>/dev/null || true
}

vector_installed() {
    [ -x "$script" ] && [ -f /data/adb/oww-modules/zygisk_vector/zygisk/armeabi-v7a.so ] &&
        [ -f /data/adb/oww-vector/stub.apk ]
}

verified_script() {
    [ ! -L "$script" ] && [ "$(stat -c %u:%a "$script" 2>/dev/null)" = 0:700 ] &&
        [ "$(sha256sum "$script" | cut -d ' ' -f 1)" = "$script_sha" ]
}

injected() {
    for pid in $(pidof zygote 2>/dev/null || true); do
        if grep -q 'libzygisk\.so' "/proc/$pid/maps" 2>/dev/null; then return 0; fi
    done
    return 1
}

framework_running() {
    pidof system_server >/dev/null 2>&1 && pidof com.heytap.wearable.systemui >/dev/null 2>&1
}

prepared() {
    [ "$(getprop ro.dalvik.vm.native.bridge)" = libzygisk.so ] &&
        grep -q ' /adb/oww-modules /data/adb/modules ' /proc/1/mountinfo
}

retryable_early_failure() {
    [ -f "$job/result" ] && [ "$(cat "$job/result")" = failed ] &&
        [ -f "$job/activation.log" ] && [ ! -e "$job.early-failure" ] &&
        [ "$(wc -l < "$job/activation.log" | tr -d ' ')" = 1 ] &&
        grep -Eq '^.{19} === activate\.sh mode=full ===$' "$job/activation.log" &&
        [ "$(getprop ro.dalvik.vm.native.bridge)" = 0 ] &&
        ! grep -Eq ' /data/adb/modules | /system/lib/liblog\.so ' /proc/1/mountinfo &&
        ! pidof vectord >/dev/null 2>&1 && ! injected
}

job_status() {
    if retryable_early_failure; then
        echo retryable
    elif [ -f "$job/result" ]; then
        cat "$job/result"
    elif [ -d "$job" ]; then
        started=$(stat -c %Y "$job" 2>/dev/null || echo 0)
        now=$(date +%s)
        if [ "$((now - started))" -lt 180 ]; then echo running; else echo interrupted; fi
    else
        echo idle
    fi
}

bridge_status() {
    cli=/data/adb/modules/zygisk_vector/cli
    if [ ! -x "$cli" ] || ! pidof vectord >/dev/null 2>&1; then echo unavailable; return; fi
    if ! modules=$(timeout 4 "$cli" modules ls 2>/dev/null); then echo unavailable; return; fi
    configured=0
    for module in io.github.oww211.watch4bridge io.github.nextoppowatch.bridge; do
        if printf '%s\n' "$modules" | module_enabled "$module"; then
            if ! scope=$(timeout 4 "$cli" scope ls "$module" 2>/dev/null); then echo unavailable; return; fi
            if printf '%s\n' "$scope" | grep -Eq '^com\.heytap\.wearable\.launcher[[:space:]]+0[[:space:]]*$'; then
                configured=$((configured + 1))
            fi
        fi
    done
    case "$configured" in
        0) echo unconfigured ;;
        1) echo scoped ;;
        *) echo duplicate ;;
    esac
}

module_enabled() {
    while read -r package _ module_state _; do
        if [ "$package" = "$1" ] && [ "$module_state" = enabled ]; then return 0; fi
    done
    return 1
}

flag() {
    key=$1
    shift
    if "$@" >/dev/null 2>&1; then value=1; else value=0; fi
    printf 'NOW_%s=%s\n' "$key" "$value"
}

case "${1:-}" in
    status)
        printf 'NOW_UID=0\nNOW_MAGISK=%s\nNOW_JOB=%s\n' "$(magisk_version)" "$(job_status)"
        flag VECTOR_INSTALLED vector_installed
        flag SCRIPT_MATCHES verified_script
        flag PREPARED prepared
        flag ZYGOTE_INJECTED injected
        flag VECTOR_RUNNING pidof vectord
        flag FRAMEWORK_RUNNING framework_running
        printf 'NOW_BRIDGE=%s\n' "$(bridge_status)"
        ;;
    log)
        [ -f "$job/activation.log" ] || fail '本次开机暂无激活日志'
        cat "$job/activation.log"
        ;;
    activate)
        [ "$(magisk_version)" = 30700 ] || fail '当前激活流程适配 MagiskSU 30.7'
        if ! vector_installed || ! verified_script; then
            fail '现有 Vector 部署缺失或激活脚本校验未通过'
        fi
        [ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ] ||
            fail '未进入系统挂载视图，激活尚未开始'
        if pidof vectord >/dev/null 2>&1 || injected; then
            fail '已有 Zygisk 或 Vector 进程，请先读取当前状态'
        fi
        umask 077
        mkdir -p "$state"
        [ -x /system/bin/setsid ] || fail '找不到框架重启所需的独立会话入口'
        lock="$job.lock"
        mkdir "$lock" 2>/dev/null || fail '已有激活请求正在提交'
        trap 'rmdir "$lock" 2>/dev/null || true' EXIT
        if retryable_early_failure; then
            mv "$job" "$job.early-failure"
        fi
        mkdir "$job" 2>/dev/null || fail '本次开机已有激活记录，请读取状态'
        if prepared; then mode=--soft-reboot-only; else mode=full; fi
        # Leave the worker outside the app and its su session while zygote restarts.
        # shellcheck disable=SC2016
        /system/bin/setsid /system/bin/sh -c '
            trap "" HUP
            script=$1
            mode=$2
            job=$3
            result=failed
            # The launcher may be idle while SquareLauncher owns HOME.
            # The app checks injection and live framework processes separately.
            if "$script" "$mode" && grep -Eq "ACTIVATE_DONE=1 READY=[01] VECTORD=[0-9]+" "$job/activation.log"; then
                result=finished
            fi
            printf "%s\n" "$result" > "$job/result.tmp" && mv "$job/result.tmp" "$job/result"
        ' nextoppo-worker "$script" "$mode" "$job" </dev/null >>"$job/activation.log" 2>&1 &
        printf 'NOW_JOB=started\n'
        ;;
    *) fail '未知运行环境操作' ;;
esac
