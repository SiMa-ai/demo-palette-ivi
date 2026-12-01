"""Supervise only the processes launched here; no sudo, downloads, or device reset."""

import argparse
import json
import os
from pathlib import Path
import shlex
import signal
import socket
import subprocess
import sys
import time
from urllib.request import urlopen
from urllib.error import URLError

ROOT = Path(__file__).resolve().parents[1]


def parser():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument(
        "--frontend-only", action="store_true", help="Connect to an existing Neat server"
    )
    p.add_argument("--backend-only", action="store_true", help="Start Neat only")
    p.add_argument("--neat-url", default=os.getenv("NEAT_URL", "http://127.0.0.1:9998"))
    p.add_argument("--neat-port", type=int, default=9998)
    p.add_argument("--model-path", default=os.getenv("NEATRIDE_MODEL_PATH"))
    p.add_argument(
        "--enable-asr",
        action="store_true",
        help="Explicitly opt in to Whisper (deferred by default)",
    )
    p.add_argument("--asr-path", default=os.getenv("WHISPER_MODEL_PATH"))
    p.add_argument("--adapter", default=os.getenv("NEATRIDE_ADAPTER", ""))
    p.add_argument("--model-name", default="neatride")
    p.add_argument("--asr-name", default="whisper")
    p.add_argument("--bind", default="0.0.0.0")
    p.add_argument("--http-port", type=int, default=5001)
    p.add_argument("--cert")
    p.add_argument("--key")
    p.add_argument("--camera-host", default=os.getenv("CAMERA_HOST", "127.0.0.1"))
    p.add_argument("--camera-port", type=int, default=int(os.getenv("CAMERA_PORT", "6000")))
    p.add_argument("--width", type=int, default=int(os.getenv("CAMERA_WIDTH", "640")))
    p.add_argument("--height", type=int, default=int(os.getenv("CAMERA_HEIGHT", "480")))
    p.add_argument("--app-python", default=os.getenv("NEATRIDE_PYTHON", sys.executable))
    p.add_argument("--neat-python", default=os.getenv("PYNEAT_PYTHON", sys.executable))
    p.add_argument("--startup-timeout", type=float, default=180)
    p.add_argument("--log-dir", type=Path, default=ROOT / ".runtime")
    p.add_argument(
        "--check", action="store_true", help="Print resolved commands without starting anything"
    )
    return p


def main():
    p = parser()
    args = p.parse_args()
    if not args.frontend_only and not args.model_path:
        p.error("--model-path or NEATRIDE_MODEL_PATH is required")
    if args.frontend_only and args.backend_only:
        p.error("--frontend-only and --backend-only cannot be combined")
    if bool(args.cert) != bool(args.key):
        p.error("--cert and --key must be supplied together")
    if args.startup_timeout <= 0:
        p.error("--startup-timeout must be positive")
    if args.enable_asr and not args.frontend_only and not args.asr_path:
        p.error("--enable-asr requires --asr-path when starting Neat")
    if not args.enable_asr:
        if args.asr_path:
            print(
                "Whisper deferred: ignoring ASR path. Use --enable-asr when ready to test it.",
                flush=True,
            )
        args.asr_path = None
    from .config import Config

    url = args.neat_url if args.frontend_only else f"http://127.0.0.1:{args.neat_port}"
    Config(
        neat_url=url,
        adapter=args.adapter,
        camera_width=args.width,
        camera_height=args.height,
        camera_port=args.camera_port,
    )
    env = dict(
        os.environ,
        NEAT_URL=url,
        NEATRIDE_MODEL=args.model_name,
        NEATRIDE_ASR_MODEL=args.asr_name,
        NEATRIDE_ASR_ENABLED=str(args.enable_asr).lower(),
        NEATRIDE_ADAPTER=args.adapter,
        CAMERA_HOST=args.camera_host,
        CAMERA_PORT=str(args.camera_port),
        CAMERA_WIDTH=str(args.width),
        CAMERA_HEIGHT=str(args.height),
        PYTHONUNBUFFERED="1",
    )
    commands = []
    if not args.frontend_only:
        command = [
            args.neat_python,
            "-m",
            "neatride_service.model_server",
            "--port",
            str(args.neat_port),
            "--model-path",
            args.model_path,
            "--model-name",
            args.model_name,
            "--asr-name",
            args.asr_name,
        ]
        if args.asr_path:
            command += ["--asr-path", args.asr_path]
        commands.append(("neat", command))
    app_command = [
        args.app_python,
        "-m",
        "neatride_service",
        "--bind",
        args.bind,
        "--port",
        str(args.http_port),
    ]
    if args.cert:
        app_command += ["--cert", args.cert, "--key", args.key]
    for name, command in commands + ([] if args.backend_only else [("app", app_command)]):
        print(f"{name}: {shlex.join(command)}", flush=True)
    print(f"Neat URL: {url}; adapter: {args.adapter or 'unconfigured'}", flush=True)
    if args.check:
        return 0
    children, handles = [], []
    stopped = False

    def stop(*_):
        nonlocal stopped
        stopped = True

    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(sig, stop)
    logdir = args.log_dir
    logdir.mkdir(parents=True, exist_ok=True)

    def launch(name, command):
        handle = (logdir / f"{name}.log").open("a")
        handles.append(handle)
        process = subprocess.Popen(
            command,
            cwd=ROOT,
            env=env,
            stdout=handle,
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        children.append((name, process))

    def check_children():
        for name, process in children:
            if process.poll() is not None:
                raise RuntimeError(
                    f"{name} exited ({process.returncode}); see {logdir / (name + '.log')}"
                )

    try:
        if not args.frontend_only:
            # Refuse to mistake an already-running server for the one we launch.
            with socket.socket() as probe:
                # Allow restart after closed HTTP connections enter TIME_WAIT.
                # An actively listening server still prevents this bind.
                probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                probe.bind(("127.0.0.1", args.neat_port))
        if not args.backend_only:
            with socket.socket() as probe:
                # Allow restart after closed HTTP connections enter TIME_WAIT.
                # An actively listening server still prevents this bind.
                probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                probe.bind((args.bind, args.http_port))
        for name, command in commands:
            launch(name, command)
        deadline = time.monotonic() + args.startup_timeout
        required = {args.model_name} | ({args.asr_name} if args.asr_path else set())
        while not stopped:
            check_children()
            try:
                with urlopen(url.rstrip("/") + "/v1/models", timeout=2) as response:
                    ids = {entry["id"] for entry in json.load(response).get("data", [])}
                if required <= ids:
                    break
            except (OSError, URLError, ValueError):
                pass
            if time.monotonic() >= deadline:
                raise RuntimeError("Timed out waiting for registered Neat models")
            time.sleep(0.25)
        if stopped:
            return 0
        if not args.backend_only:
            launch("app", app_command)
            print(
                f"NeatRide: {'https' if args.cert else 'http'}://{args.bind}:{args.http_port}; logs: {logdir}",
                flush=True,
            )
        while not stopped:
            check_children()
            time.sleep(0.25)
        return 0
    except Exception as exc:
        print(str(exc), file=sys.stderr)
        return 1
    finally:
        # Terminate app before backend, including any sender subprocesses we own.
        for _, process in reversed(children):
            try:
                os.killpg(process.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
        deadline = time.monotonic() + 8
        for _, process in reversed(children):
            try:
                process.wait(timeout=max(0.1, deadline - time.monotonic()))
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(process.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                process.wait()
        for handle in handles:
            handle.close()


if __name__ == "__main__":
    raise SystemExit(main())
