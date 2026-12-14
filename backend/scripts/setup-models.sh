#!/usr/bin/env bash
set -euo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
python="${NEATRIDE_PYTHON:-python3}"
if [[ -z "${NEATRIDE_PYTHON:-}" && -x "$root/.venv/bin/python" ]]; then
  python="$root/.venv/bin/python"
fi
exec "$python" -m neatride_service.setup_models --root "$root" "$@"
