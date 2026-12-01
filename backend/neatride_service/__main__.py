import argparse
import logging
import signal
import threading
from werkzeug.serving import make_server
from .app import create_app
from .config import Config


def main():
    parser = argparse.ArgumentParser(description="NeatRide companion and API service over Neat")
    parser.add_argument("--bind", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=5001)
    parser.add_argument("--cert")
    parser.add_argument("--key")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("--cert and --key must be supplied together")
    logging.basicConfig(
        level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s"
    )
    app = create_app(Config.from_env())
    http = make_server(
        args.bind,
        args.port,
        app,
        threaded=True,
        ssl_context=(args.cert, args.key) if args.cert else None,
    )
    stopping = threading.Event()

    def stop(*_):
        if not stopping.is_set():
            stopping.set()
            threading.Thread(target=http.shutdown, daemon=True).start()

    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(sig, stop)
    try:
        http.serve_forever()
    finally:
        app.extensions["neatride"].close()
        http.server_close()


if __name__ == "__main__":
    main()
