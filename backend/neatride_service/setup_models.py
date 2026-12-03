"""Retrieve or reuse deployed models and configure Palette IVI without editing .env."""

import argparse
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import tempfile


FILES = {
    "NEATRIDE_MODEL_PATH": (("devkit/vlm_config.json",),),
    "WHISPER_MODEL_PATH": (("devkit/whisper_config.json", "whisper_config.json"),),
    "NEATRIDE_KOKORO_BUNDLE": (("engine.py",), ("serve.py",)),
    "NEATRIDE_DEVICE_WAKE_DIR": tuple(
        (name,)
        for name in (
            "encoder.onnx",
            "decoder.onnx",
            "joiner.onnx",
            "tokens.txt",
            "keywords.txt",
            "silero_vad.onnx",
        )
    ),
}


def deployed_path(value, key, root):
    path = Path(value).expanduser()
    if not path.is_absolute():
        path = root / path
    path = path.resolve()
    if key == "NEATRIDE_MODEL_PATH" and path.name == "devkit":
        path = path.parent
    for alternatives in FILES[key]:
        match = next((path / name for name in alternatives if (path / name).is_file()), None)
        if match is None:
            raise ValueError(f"{key}: {path} must contain {' or '.join(alternatives)}")
        if match.suffix == ".json":
            with match.open() as handle:
                if not isinstance(json.load(handle), dict):
                    raise ValueError(f"Expected a JSON object in {match}")
    return str(path)


def literal_setting(text, key):
    match = re.search(rf"^(?:export\s+)?{key}=(.*)$", text, re.M)
    if match:
        parts = shlex.split(match.group(1), comments=True)
        if len(parts) == 1 and not any(c in parts[0] for c in "$`"):
            return parts[0]
    return None


def save_config(path, text, updates):
    for key, value in updates.items():
        assignment = f"{key}={shlex.quote(value)}"
        pattern = rf"^(?:export\s+)?{key}=.*$"
        if re.search(pattern, text, re.M):
            text = re.sub(pattern, lambda _: assignment, text, flags=re.M)
        else:
            text = text.rstrip("\n") + "\n" + assignment + "\n"
    path.parent.mkdir(parents=True, exist_ok=True)
    mode = path.stat().st_mode & 0o777 if path.exists() else 0o600
    fd, temporary = tempfile.mkstemp(prefix=".env-", dir=path.parent)
    try:
        with os.fdopen(fd, "w") as handle:
            handle.write(text)
        os.chmod(temporary, mode)
        os.replace(temporary, path)
    finally:
        Path(temporary).unlink(missing_ok=True)


def configure(args):
    root = args.root.expanduser().resolve()
    config = root / ".env"
    text = (
        config.read_text()
        if config.exists()
        else (root / "config/neatride.env.example").read_text()
    )
    updates = {}
    model = args.model_path
    receipt = None
    if args.model_id:
        command = [
            "sima-cli",
            "models",
            "download",
            "--branch",
            args.model_branch,
            "--id",
            args.model_id,
            "--variant",
            args.model_variant,
            "--output",
            str(root / "models"),
            "--json",
        ]
        if args.model_staging:
            command.append("--staging")
        result = subprocess.run(command, check=True, stdout=subprocess.PIPE, text=True)
        receipt = json.loads(result.stdout)
        if (
            not isinstance(receipt, dict)
            or not isinstance(receipt.get("path"), str)
            or not receipt["path"].strip()
        ):
            raise ValueError("sima-cli did not return a model directory path")
        model = receipt["path"]
    if not model:
        existing = literal_setting(text, "NEATRIDE_MODEL_PATH")
        if existing:
            try:
                model = deployed_path(existing, "NEATRIDE_MODEL_PATH", root)
            except ValueError:
                pass
        if not model:
            candidates = sorted(
                {str(p.parent.parent) for p in (root / "models").glob("**/devkit/vlm_config.json")}
            )
            if len(candidates) == 1:
                model = candidates[0]
            elif len(candidates) > 1:
                raise ValueError(
                    "Multiple deployed chat models found; select one with --model-path"
                )
    if model:
        updates["NEATRIDE_MODEL_PATH"] = deployed_path(model, "NEATRIDE_MODEL_PATH", root)
    for key, value in (
        ("WHISPER_MODEL_PATH", args.asr_path),
        ("NEATRIDE_KOKORO_BUNDLE", args.kokoro_bundle),
        ("NEATRIDE_DEVICE_WAKE_DIR", args.wake_dir),
    ):
        if value:
            updates[key] = deployed_path(value, key, root)
    if not model:
        message = (
            "No deployed chat model selected. Run setup-models.sh with --model-path PATH "
            "or --model-id ID --model-variant VARIANT from the Model Browser."
        )
        if args.if_available and not updates:
            print(message)
            return 0
        raise ValueError(message)
    if receipt is not None:
        (root / "models").mkdir(parents=True, exist_ok=True)
    save_config(config, text, updates)
    if receipt is not None:
        # Store provenance fields, never signed download URLs or credentials.
        record = {
            k: receipt[k]
            for k in ("run_id", "model_id", "variant_id", "manifest_sha256", "path")
            if k in receipt
        }
        (root / "models/setup-receipt.json").write_text(json.dumps(record, indent=2) + "\n")
    print(f"Model paths configured in {config}. Existing device and unrelated settings preserved.")
    print(
        "Start the API/model server with bash scripts/start-demo.sh; voice/camera need their configured services."
    )
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd())
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--model-path", default=os.getenv("DEMO_IVI_MODEL_PATH"))
    group.add_argument("--model-id", default=os.getenv("DEMO_IVI_MODEL_ID"))
    parser.add_argument("--model-variant", default=os.getenv("DEMO_IVI_MODEL_VARIANT"))
    parser.add_argument("--model-branch", default=os.getenv("DEMO_IVI_MODEL_BRANCH", "main"))
    parser.add_argument("--model-staging", action="store_true")
    parser.add_argument("--asr-path", default=os.getenv("DEMO_IVI_ASR_PATH"))
    parser.add_argument("--kokoro-bundle", default=os.getenv("DEMO_IVI_KOKORO_BUNDLE"))
    parser.add_argument("--wake-dir", default=os.getenv("DEMO_IVI_WAKE_DIR"))
    parser.add_argument("--if-available", action="store_true", help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    if bool(args.model_id) != bool(args.model_variant):
        parser.error("--model-id and --model-variant must be provided together")
    if args.model_path and args.model_id:
        parser.error("Choose either an installed model path or a registry model ID")
    try:
        return configure(args)
    except subprocess.CalledProcessError as exc:
        parser.exit(
            1, f"Model download failed. Existing configuration was not changed.\n{exc.stderr or ''}"
        )
    except (OSError, ValueError) as exc:
        parser.exit(1, f"Model setup failed: {exc}\n")


if __name__ == "__main__":
    raise SystemExit(main())
