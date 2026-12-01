#!/usr/bin/env bash
set -euo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
config="${NEATRIDE_CONFIG:-$root/.env}"
[[ -f "$config" ]] || { echo 'Copy config/neatride.env.example to .env and configure model paths.' >&2; exit 1; }
set -a
source "$config"
set +a
: "${NEATRIDE_MODEL_PATH:?Set the Gemma4 model path}"
asr_args=()
if [[ -n "${WHISPER_MODEL_PATH:-}" ]]; then
  asr_args=(--enable-asr --asr-path "$WHISPER_MODEL_PATH")
fi
exec "${NEATRIDE_PYTHON:-python3}" -m neatride_service.launcher \
  --model-path "$NEATRIDE_MODEL_PATH" "${asr_args[@]}" "$@"
