#!/usr/bin/env bash
set -euo pipefail
package_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
apk="${1:?Expected the APK filename}"
[[ "${2:-}" == --signed ]] || {
  echo 'This APK is unsigned. Use the debug- or release-signed CI build instead.' >&2
  exit 1
}
[[ "$apk" == "$(basename -- "$apk")" && -f "$package_dir/$apk" ]] || {
  echo 'The selected APK is missing.' >&2; exit 1;
}
command -v adb >/dev/null || { echo 'Install Android platform-tools (adb) on this host first.' >&2; exit 1; }
adb_args=()
if [[ -n "${ANDROID_SERIAL:-}" ]]; then
  adb_args=(-s "$ANDROID_SERIAL")
else
  devices=()
  while IFS= read -r serial; do devices+=("$serial"); done < <(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
  [[ "${#devices[@]}" -eq 1 ]] || {
    echo 'Connect and authorize exactly one Android tablet, or set ANDROID_SERIAL.' >&2; exit 1;
  }
  adb_args=(-s "${devices[0]}")
fi
api="$(adb "${adb_args[@]}" shell getprop ro.build.version.sdk | tr -d '\r\n')"
[[ "$api" =~ ^[0-9]+$ && "$api" -ge 28 ]] || {
  echo 'The selected tablet must run Android 9 (API 28) or newer.' >&2; exit 1;
}
adb "${adb_args[@]}" install -r "$package_dir/$apk"
echo 'Installed demo-ivi APK. Open the app and configure the DevKit backend address.'
