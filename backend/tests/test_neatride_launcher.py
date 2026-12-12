import json
import os
from contextlib import chdir
from unittest.mock import Mock, patch
from pathlib import Path
import signal
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from urllib.request import Request, urlopen
from urllib.error import URLError

ROOT = Path(__file__).resolve().parents[1]


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class LauncherTests(unittest.TestCase):
    def test_installed_launcher_preserves_runtime_paths_for_both_children(self):
        from neatride_service import launcher

        with tempfile.TemporaryDirectory() as directory, chdir(directory):
            runtime = Path.cwd()
            for name in ("models/gemma4-e4b-mixed", "models/whisper", "wake"):
                (runtime / name).mkdir(parents=True)
            (runtime / "voice.onnx").touch()
            child = Mock()
            child.poll.return_value = None
            response = Mock()
            response.read.return_value = b'{"data":[{"id":"neatride"},{"id":"whisper"}]}'
            http = Mock()
            http.__enter__ = Mock(return_value=response)
            http.__exit__ = Mock(return_value=False)
            args = [
                "launcher",
                "--model-path",
                "models/gemma4-e4b-mixed",
                "--enable-asr",
                "--asr-path",
                "models/whisper",
            ]
            with (
                patch.object(sys, "argv", args),
                patch.dict(
                    os.environ,
                    {"NEATRIDE_DEVICE_WAKE_DIR": "wake", "NEATRIDE_PIPER_MODEL": "voice.onnx"},
                ),
                patch.object(launcher.subprocess, "Popen", return_value=child) as popen,
                patch.object(launcher, "urlopen", return_value=http),
                patch.object(launcher.socket, "socket"),
                patch.object(launcher.signal, "signal"),
                patch.object(launcher.os, "killpg"),
                patch.object(launcher.time, "sleep", side_effect=RuntimeError("test stop")),
            ):
                self.assertEqual(launcher.main(), 1)
            self.assertEqual(popen.call_count, 2)
            for call in popen.call_args_list:
                self.assertEqual(call.kwargs["cwd"], runtime)
                env = call.kwargs["env"]
                self.assertTrue((call.kwargs["cwd"] / env["NEATRIDE_DEVICE_WAKE_DIR"]).is_dir())
                self.assertTrue((call.kwargs["cwd"] / env["NEATRIDE_PIPER_MODEL"]).is_file())
            command = popen.call_args_list[0].args[0]
            for option in ("--model-path", "--asr-path"):
                self.assertTrue((runtime / command[command.index(option) + 1]).is_dir())
            self.assertTrue((runtime / ".runtime/neat.log").is_file())
            self.assertTrue((runtime / ".runtime/app.log").is_file())

    def test_real_http_start_chat_and_owned_process_shutdown(self):
        neat_port, app_port = free_port(), free_port()
        while app_port == neat_port:
            app_port = free_port()
        with tempfile.TemporaryDirectory() as directory:
            process = subprocess.Popen(
                [
                    sys.executable,
                    "-m",
                    "neatride_service.launcher",
                    "--model-path",
                    "/models/test-gemma4",
                    "--neat-python",
                    str(ROOT / "tests/fake_neat.py"),
                    "--app-python",
                    sys.executable,
                    "--neat-port",
                    str(neat_port),
                    "--http-port",
                    str(app_port),
                    "--bind",
                    "127.0.0.1",
                    "--adapter",
                    "math",
                    "--startup-timeout",
                    "5",
                    "--log-dir",
                    directory,
                ],
                cwd=ROOT,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.PIPE,
            )
            try:
                base = f"http://127.0.0.1:{app_port}"
                deadline = time.monotonic() + 8
                while True:
                    try:
                        with urlopen(base + "/ready", timeout=0.5) as response:
                            self.assertEqual(json.load(response)["status"], "ready")
                        break
                    except (OSError, URLError):
                        if process.poll() is not None or time.monotonic() > deadline:
                            self.fail(
                                "Launcher did not become ready: "
                                + (
                                    process.stderr.read().decode()
                                    if process.poll() is not None
                                    else "still running; "
                                )
                                + "\n".join(
                                    f.name + ": " + f.read_text(errors="replace")[-3000:]
                                    for f in Path(directory).glob("*.log")
                                )
                            )
                        time.sleep(0.1)
                request = Request(
                    base + "/api/turns",
                    data=json.dumps({"text": "Hello", "stream": False}).encode(),
                    headers={"Content-Type": "application/json"},
                )
                with urlopen(request, timeout=3) as response:
                    result = json.load(response)
                self.assertEqual(
                    json.loads(result["choices"][0]["message"]["content"]), {"reply": "hello"}
                )
                with urlopen(base + "/api/lora", timeout=2) as response:
                    self.assertFalse(json.load(response)["lora"]["enabled"])
                process.send_signal(signal.SIGTERM)
                self.assertEqual(process.wait(timeout=12), 0)
                for port in (neat_port, app_port):
                    with socket.socket() as sock:
                        self.assertNotEqual(sock.connect_ex(("127.0.0.1", port)), 0)
                # Reuse the exact ports immediately after real HTTP traffic.
                args = process.args
                process.communicate()
                process = subprocess.Popen(
                    args, cwd=ROOT, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE
                )
                deadline = time.monotonic() + 8
                while True:
                    try:
                        with urlopen(base + "/ready", timeout=0.5) as response:
                            self.assertEqual(json.load(response)["status"], "ready")
                        break
                    except (OSError, URLError):
                        if process.poll() is not None or time.monotonic() > deadline:
                            self.fail("Immediate restart on the same ports failed")
                        time.sleep(0.1)
            finally:
                if process.poll() is None:
                    process.send_signal(signal.SIGTERM)
                    process.wait(timeout=12)
                process.communicate()

    def test_live_listener_is_still_rejected(self):
        with socket.socket() as listener:
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            listener.bind(("127.0.0.1", 0))
            listener.listen()
            result = subprocess.run(
                [
                    sys.executable,
                    "-m",
                    "neatride_service.launcher",
                    "--frontend-only",
                    "--bind",
                    "127.0.0.1",
                    "--http-port",
                    str(listener.getsockname()[1]),
                ],
                cwd=ROOT,
                capture_output=True,
                text=True,
                timeout=5,
            )
            self.assertEqual(result.returncode, 1)
            self.assertIn("Address already in use", result.stderr)

    def test_whisper_path_does_not_enable_loading_without_opt_in(self):
        result = subprocess.run(
            [
                sys.executable,
                "-m",
                "neatride_service.launcher",
                "--check",
                "--model-path",
                "/models/gemma4",
                "--asr-path",
                "/models/whisper",
            ],
            cwd=ROOT,
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        command = next(line for line in result.stdout.splitlines() if line.startswith("neat:"))
        self.assertNotIn("--asr-path", command)
        self.assertIn("Whisper deferred", result.stdout)


if __name__ == "__main__":
    unittest.main()
