"""Host deployed chat and optional Whisper models through Neat's public API."""

import argparse
import logging
from pathlib import Path
import signal
import threading


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=9998)
    parser.add_argument("--model-path", type=Path, required=True)
    parser.add_argument("--model-name", default="neatride")
    parser.add_argument(
        "--asr-path", type=Path, help="Deployed Whisper directory; omit to disable ASR"
    )
    parser.add_argument("--asr-name", default="whisper")
    args = parser.parse_args()
    if not (args.model_path / "devkit/vlm_config.json").is_file():
        parser.error("Chat model must be a deployed directory containing devkit/vlm_config.json")
    if args.asr_path and not any(
        (args.asr_path / p).is_file() for p in ("devkit/whisper_config.json", "whisper_config.json")
    ):
        parser.error("ASR path must contain a deployed whisper_config.json")
    if args.asr_path and args.asr_name == args.model_name:
        parser.error("Chat and ASR served names must be different")
    import pyneat as neat

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    options = neat.genai.GenAIServerOptions()
    options.host, options.port = args.host, args.port
    server = neat.genai.GenAIServer(options)
    stopping = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(sig, lambda *_: stopping.set())
    try:
        server.add_model(str(args.model_path), args.model_name)
        if args.asr_path:
            server.add_model(str(args.asr_path), args.asr_name)
        server.start()
        logging.info(
            "Neat listening on %s:%s; models=%s", args.host, args.port, server.model_names()
        )
        stopping.wait()
    finally:
        server.stop()


if __name__ == "__main__":
    main()
