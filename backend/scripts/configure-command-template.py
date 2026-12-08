#!/usr/bin/env python3
"""Configure an assistant-only Gemma4 JSON prefix; restart inference afterward."""

import argparse
import json
import os
from pathlib import Path
import tempfile

GENERATION_MARKER = "{{- '<|turn>model\\n' -}}"
JSON_PREFIX = """
        {%- if messages and messages[0]['role'] == 'system' and 'NEATRIDE_JSON_V1' in messages[0]['content'] -%}
            {{- '{"' -}}
        {%- endif -%}"""


def atomic_write(path, data):
    """Replace a complete file without leaving a partially written model config."""
    fd, temporary = tempfile.mkstemp(dir=path.parent, prefix=path.name + ".")
    try:
        with os.fdopen(fd, "wb") as output:
            output.write(data)
            output.flush()
            os.fsync(output.fileno())
        if path.exists():
            os.chmod(temporary, path.stat().st_mode & 0o777)
        os.replace(temporary, path)
    finally:
        Path(temporary).unlink(missing_ok=True)


def configure(model, restore=False):
    directory = model / "devkit"
    config = directory / "vlm_config.json"
    backup = directory / "neatride-original-vlm_config.json"
    if restore:
        atomic_write(config, backup.read_bytes())
        return
    original = (directory / "chat_template.jinja").read_text()
    if original.count(GENERATION_MARKER) != 1:
        raise ValueError("Expected exactly one generation marker; configuration unchanged")
    template = original.replace(GENERATION_MARKER, GENERATION_MARKER + JSON_PREFIX)
    data = json.loads(config.read_text())
    data["pipeline_cfg"]["chat_template"] = template
    encoded = (json.dumps(data, indent=2) + "\n").encode()
    # Never overwrite the original backup during a repeated configuration run.
    if not backup.exists():
        with backup.open("xb") as output:
            output.write(config.read_bytes())
    atomic_write(directory / "neatride-command-chat-template.jinja", template.encode())
    atomic_write(config, encoded)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("--restore", action="store_true")
    args = parser.parse_args()
    try:
        configure(args.model, args.restore)
    except (OSError, ValueError, KeyError) as error:
        parser.error(str(error))
    print("Configuration updated; match NEATRIDE_ASSISTANT_JSON_PREFILL and restart inference.")


if __name__ == "__main__":
    main()
