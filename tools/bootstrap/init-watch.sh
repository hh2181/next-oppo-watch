#!/usr/bin/env sh
set -eu

DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
SCRIPT="$DIR/r.sh"
EXPECTED_SHA=e14dd850f0e63ce2ee253ed1b93eda06061b57ce6ad5dca6c74f90395c41a589

[ -f "$SCRIPT" ] || { echo "Missing $SCRIPT" >&2; exit 1; }
command -v adb >/dev/null 2>&1 || { echo "adb not found in PATH" >&2; exit 1; }

MODEL=$(adb shell getprop ro.product.model | tr -d '\r')
DISPLAY_ID=$(adb shell getprop ro.build.display.id | tr -d '\r')
[ "$MODEL" = OWW211 ] || { echo "Unsupported model: $MODEL (expected OWW211)" >&2; exit 1; }
[ "$DISPLAY_ID" = OWW211_11_A.142 ] || { echo "Unsupported firmware: $DISPLAY_ID (expected OWW211_11_A.142)" >&2; exit 1; }

adb push "$SCRIPT" /data/local/tmp/r.sh
adb shell chmod 755 /data/local/tmp/r.sh
REMOTE_SHA=$(adb shell sha256sum /data/local/tmp/r.sh | tr -d '\r' | cut -d ' ' -f 1)
[ "$REMOTE_SHA" = "$EXPECTED_SHA" ] || { echo "SHA-256 mismatch: $REMOTE_SHA" >&2; exit 1; }

echo "OK: /data/local/tmp/r.sh verified and ready (persists across reboots)."
