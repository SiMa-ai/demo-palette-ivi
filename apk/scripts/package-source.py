#!/usr/bin/env python3
"""Create a source-only review archive; never collect a whole working directory."""

import argparse
import hashlib
import json
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
FILES = [
    "README.md",
    "THIRD_PARTY.md",
    ".gitignore",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    "app/build.gradle.kts",
    "app/proguard-rules.pro",
]
TREES = [
    "gradle/wrapper",
    "scripts",
    "app/src/main",
    "app/src/test",
    "app/libs",
    "assets-provenance",
]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "dist/neatride-android-source.zip")
    args = parser.parse_args()
    paths = {ROOT / name for name in FILES}
    for tree in TREES:
        paths.update(p for p in (ROOT / tree).rglob("*") if p.is_file())
    paths = sorted(p for p in paths if "__pycache__" not in p.parts and p.name != ".DS_Store")
    manifest = {}
    for path in paths:
        if path.is_symlink() or not path.is_file():
            raise SystemExit(f"Missing file or unexpected symlink: {path}")
        if path.suffix in {".jks", ".keystore", ".apk", ".log", ".pyc"}:
            raise SystemExit(f"Unexpected distributable: {path}")
        manifest[str(path.relative_to(ROOT))] = hashlib.sha256(path.read_bytes()).hexdigest()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.output, "w", zipfile.ZIP_DEFLATED) as archive:
        for path in paths:
            archive.write(path, "neatride-android/" + str(path.relative_to(ROOT)))
        archive.writestr("neatride-android/SHA256SUMS.json", json.dumps(manifest, indent=2) + "\n")
    print(f"{args.output}: {len(paths)} source/assets files; SHA-256 manifest included")


if __name__ == "__main__":
    main()
