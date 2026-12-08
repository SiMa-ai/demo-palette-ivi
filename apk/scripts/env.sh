#!/usr/bin/env bash
set -euo pipefail
NEATRIDE_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ -z "${JAVA_HOME:-}" ]]; then
    if [[ -x /usr/libexec/java_home ]]; then
        export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
    elif command -v java >/dev/null 2>&1; then :
    else
        echo 'Install JDK 17 and set JAVA_HOME (or add java to PATH).' >&2; exit 1
    fi
fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
if [[ -z "${ANDROID_HOME:-}" && -n "${ANDROID_SDK_ROOT:-}" ]]; then export ANDROID_HOME="$ANDROID_SDK_ROOT"; fi
if [[ -n "${ANDROID_HOME:-}" ]]; then export PATH="$ANDROID_HOME/platform-tools:$PATH"; fi
if [[ -z "${ANDROID_HOME:-}" && ! -f "$NEATRIDE_ROOT/local.properties" ]]; then
    echo 'Set ANDROID_HOME to your Android SDK, or configure sdk.dir in local.properties.' >&2; exit 1
fi
