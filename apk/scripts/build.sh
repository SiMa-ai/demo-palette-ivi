#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/env.sh"
cd "$NEATRIDE_ROOT"
if [[ $# -eq 0 ]]; then set -- assembleDebug; fi
exec ./gradlew "$@"
