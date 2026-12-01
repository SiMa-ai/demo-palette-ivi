#!/usr/bin/env bash
set -euo pipefail
NEATRIDE_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$NEATRIDE_ROOT"
exec "${NEATRIDE_PYTHON:-python3}" -m neatride_service.launcher "$@"
