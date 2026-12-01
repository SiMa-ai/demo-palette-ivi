#!/usr/bin/env bash
set -euo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
set -a
source "${NEATRIDE_CONFIG:-$root/.env}"
set +a
: "${NEATRIDE_KOKORO_BUNDLE:?Set the Kokoro bundle directory}"
exec "${NEATRIDE_PYTHON:-python3}" scripts/serve-kokoro.py "$NEATRIDE_KOKORO_BUNDLE" "$@"
