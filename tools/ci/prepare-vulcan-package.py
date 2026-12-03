"""Generate sima-cli component metadata alongside the CI build outputs."""

import argparse
import hashlib
import json
import shlex
import shutil
import subprocess
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def prepare(component, directory, version, commit):
    directory = Path(directory)
    suffix = "*.whl" if component == "backend" else "*.apk"
    payloads = list(directory.glob(suffix))
    if len(payloads) != 1:
        raise ValueError(f"Expected one {component} payload, found {len(payloads)}")
    payload = payloads[0]
    script = f"install-{component}.sh"
    shutil.copyfile(ROOT / "tools/install" / script, directory / script)
    resources = [payload.name, script]
    metadata = {
        "name": "demo-ivi" if component == "backend" else "demo-ivi-apk",
        "version": version,
        "release": commit,
        "description": "demo-palette-ivi " + component,
        "source_revision": commit,
    }
    command = f"bash {script} {shlex.quote(payload.name)}"
    if component == "backend":
        bundle = directory / "demo-ivi-backend-support.tar.gz"
        with tarfile.open(bundle, "w:gz") as archive:
            paths = subprocess.check_output([
                "git", "-C", str(ROOT), "ls-files", "-z", "--", "backend/scripts",
                "backend/config", "backend/README.md", "backend/requirements.txt",
                "backend/requirements-device-wake.txt",
            ]).decode().split("\0")
            for name in sorted(filter(None, paths)):
                archive.add(ROOT / name, arcname=str(Path(name).relative_to("backend")))
        resources.append(bundle.name)
        metadata["platforms"] = [{
            "type": "board", "compatible_with": ["modalix", "modalix-som", "modalix-dvt"],
            "devkit_sw": "elxr",
        }]
    else:
        signed = not payload.name.endswith("-unsigned.apk")
        metadata["platforms"] = [{"type": "host", "os": ["linux", "mac"]}]
        signing = "unsigned" if not signed else "debug" if payload.name.endswith("-debug.apk") else "release"
        metadata["apk"] = {"signed": signed, "signing": signing,
                           "application_id": "ai.sima.codriver", "min_android_api": 28}
        if not signed:
            metadata["description"] += " (unsigned verification build; signing required for installation)"
        elif signing == "debug":
            metadata["description"] += " (debug-signed test build)"
        command += " --signed" if signed else " --unsigned"
    metadata["resources"] = resources
    metadata["resources-checksum"] = {
        name: hashlib.sha256((directory / name).read_bytes()).hexdigest() for name in resources
    }
    metadata["installation"] = {"script": command}
    name = "metadata.json" if component == "backend" else "metadata-apk.json"
    (directory / name).write_text(json.dumps(metadata, indent=2) + "\n")
    return metadata


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("component", choices=("backend", "apk"))
    parser.add_argument("--directory", type=Path, required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--commit", required=True)
    args = parser.parse_args()
    prepare(args.component, args.directory, args.version, args.commit)


if __name__ == "__main__":
    main()
