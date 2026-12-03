"""Package a clean committed component for the external artifact pipeline."""

import argparse
import hashlib
import io
import json
import subprocess
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def git(*args):
    return subprocess.check_output(["git", "-C", str(ROOT), *args])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("component", choices=("backend", "apk"))
    parser.add_argument("--apk-file", type=Path)
    args = parser.parse_args()
    if git("status", "--porcelain", "--untracked-files=all").strip():
        parser.error(
            "Commit source changes before packaging; working tree must be clean."
        )
    revision = git("rev-parse", "HEAD").decode().strip()
    payload = {}
    if args.component == "backend":
        if args.apk_file:
            parser.error("--apk-file is only valid for the apk component")
        names = (
            git("ls-tree", "-r", "--name-only", "-z", "HEAD", "--", "backend/")
            .decode()
            .split("\0")
        )
        for name in filter(None, names):
            payload[name] = git("show", f"HEAD:{name}")
    else:
        if not args.apk_file or not args.apk_file.is_file():
            parser.error("--apk-file must point to a built, signed APK")
        subprocess.run(
            ["apksigner", "verify", "--verbose", str(args.apk_file)], check=True
        )
        payload["NeatRide.apk"] = args.apk_file.read_bytes()
    manifest = {
        "project": "NeatRide",
        "component": args.component,
        "source_revision": revision,
        "sha256": {
            name: hashlib.sha256(data).hexdigest() for name, data in payload.items()
        },
    }
    payload["artifact.json"] = (json.dumps(manifest, indent=2) + "\n").encode()
    output = ROOT / "dist" / f"neatride-{args.component}-{revision[:12]}.tar.gz"
    output.parent.mkdir(exist_ok=True)
    with tarfile.open(output, "w:gz") as archive:
        for name, data in sorted(payload.items()):
            entry = tarfile.TarInfo(name)
            entry.size = len(data)
            entry.mode = 0o755 if name.endswith(".sh") else 0o644
            archive.addfile(entry, io.BytesIO(data))
    print(output)


if __name__ == "__main__":
    main()
