"""Serve a separately installed Kokoro-SiMa bundle on loopback."""

import argparse
import logging
from pathlib import Path
import signal
import sys
import threading


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("--port", type=int, default=8089)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--output", type=Path, default=Path(".runtime/kokoro"))
    args = parser.parse_args()
    if not all((args.bundle / name).is_file() for name in ("engine.py", "serve.py")):
        parser.error("Bundle must contain engine.py and serve.py")
    sys.path.insert(0, str(args.bundle.resolve()))
    from engine import Kokoro
    from serve import Handler, Jobs, Server

    logging.basicConfig(level=logging.INFO)
    jobs = Jobs(args.output.resolve(), lambda: Kokoro(languages=["a"], threads=args.threads))
    server = Server(("127.0.0.1", args.port), Handler)
    server.jobs = jobs
    for sig in (signal.SIGTERM, signal.SIGINT):
        signal.signal(sig, lambda *_: threading.Thread(target=server.shutdown, daemon=True).start())
    try:
        server.serve_forever(poll_interval=0.2)
    finally:
        jobs.close()
        server.server_close()


if __name__ == "__main__":
    main()
