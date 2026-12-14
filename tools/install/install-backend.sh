#!/usr/bin/env bash
set -euo pipefail
package_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
wheel="${1:?Expected the backend wheel filename}"
[[ "$(uname -s)" == Linux && "$(uname -m)" == aarch64 ]] || {
  echo 'Install this component on a Modalix DevKit running eLxr (Linux aarch64).' >&2
  exit 1
}
[[ "$wheel" == "$(basename -- "$wheel")" && -f "$package_dir/$wheel" ]] || {
  echo 'The selected backend wheel is missing.' >&2; exit 1;
}
support="$package_dir/demo-ivi-backend-support"
[[ -f "$support/config/neatride.env.example" ]] || {
  echo 'Extract demo-ivi-backend-support.tar.gz alongside this script first.' >&2; exit 1;
}
python="${PYNEAT_PYTHON:-${NEATRIDE_PYTHON:-python3}}"
if [[ -z "${PYNEAT_PYTHON:-}${NEATRIDE_PYTHON:-}" && -x "$HOME/pyneat/bin/python" ]]; then
  python="$HOME/pyneat/bin/python"
fi
"$python" - <<'PY'
import sys
if sys.version_info < (3, 11):
    raise SystemExit("Python 3.11+ is required; set PYNEAT_PYTHON to the SDK-supported interpreter.")
try:
    import pyneat
    pyneat.genai.GenAIServer
except (ImportError, AttributeError) as exc:
    raise SystemExit("Install the SDK-compatible pyneat runtime first, or set PYNEAT_PYTHON.") from exc
PY
target="${DEMO_IVI_HOME:-$HOME/.local/share/demo-ivi}"
mkdir -p "$target"
"$python" -m venv --system-site-packages "$target/.venv"
# A venv made from another venv does not inherit the parent's site-packages.
# Preserve access to the installed SDK bindings without modifying that environment.
sdk_sites="$("$python" -c 'import json, site; print(json.dumps(site.getsitepackages()))')"
"$target/.venv/bin/python" - "$sdk_sites" <<'PY'
import json
from pathlib import Path
import site
import sys
destination = Path(site.getsitepackages()[0])
paths = [str(Path(path).resolve()) for path in json.loads(sys.argv[1])
         if Path(path).is_dir() and Path(path).resolve() != destination.resolve()]
(destination / "demo-ivi-sdk.pth").write_text("\n".join(paths) + "\n")
PY
"$target/.venv/bin/python" -m pip install --upgrade "$package_dir/$wheel"
"$target/.venv/bin/python" -c 'import pyneat; assert hasattr(pyneat.genai, "GenAIServer")'
cp -R "$support/scripts" "$support/config" "$target/"
cp "$support/README.md" "$support/requirements.txt" "$support/requirements-device-wake.txt" "$target/"
if [[ ! -e "$target/.env" ]]; then
  cp "$support/config/neatride.env.example" "$target/.env"
fi
printf 'Installed demo-ivi backend in %s\n' "$target"
"$target/.venv/bin/python" -m neatride_service.setup_models --root "$target" --if-available
printf 'To configure/download models later: bash %q\n' "$target/scripts/setup-models.sh"
printf 'Start manually after model setup:\n'
printf 'NEATRIDE_PYTHON=%q bash %q\n' "$target/.venv/bin/python" "$target/scripts/start-demo.sh"
