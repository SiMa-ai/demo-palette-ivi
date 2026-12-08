#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/env.sh"
APK="${NEATRIDE_APK:-$NEATRIDE_ROOT/app/build/outputs/apk/debug/app-debug.apk}"
if [[ ! -f "$APK" ]]; then
    echo "APK not found: $APK. Run scripts/build.sh assembleDebug first, or set NEATRIDE_APK." >&2; exit 1
fi
command -v adb >/dev/null || { echo 'Add Android SDK platform-tools to PATH.' >&2; exit 1; }
exec adb "$@" install -r "$APK"
