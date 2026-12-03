"""Opt-in continuous USB capture with a bounded, fresh-frame handoff."""

import collections
import logging
import select
import subprocess
import threading
import time


class ContinuousPCM:
    def __init__(self, device, allowed):
        self.device, self.allowed = device, allowed
        self.condition = threading.Condition()
        self.frames = collections.deque(maxlen=4)  # At most 80ms, never a turn backlog.
        self.observer = None
        self.history = collections.deque(maxlen=75)
        self.handoff = None
        self.error = ""
        self.pid = None
        threading.Thread(target=self._run, daemon=True, name="m6-pcm-drain").start()

    def fresh(self):
        with self.condition:
            self.frames.clear()
            if self.handoff is not None:
                # Transfer the bounded interruption audio exactly once.
                self.frames = collections.deque(self.handoff, maxlen=600)
                self.handoff = None

    def hold_handoff(self, preroll_frames=75):
        with self.condition:
            self.handoff = collections.deque(
                list(self.history)[-preroll_frames:] if preroll_frames > 0 else [], maxlen=600
            )  # 12s / 384KB maximum through cancellation.

    def discard_handoff(self):
        with self.condition:
            self.handoff = None

    def read(self, timeout=0.1):
        with self.condition:
            self.condition.wait_for(lambda: self.frames or self.error, timeout)
            if self.error:
                raise RuntimeError(self.error)
            result = self.frames.popleft() if self.frames else None
            if not self.frames:
                self.frames = collections.deque(maxlen=4)
            return result

    def _run(self):
        while True:
            if not self.allowed():
                self.fresh()
                time.sleep(0.05)
                continue
            proc = None
            try:
                proc = subprocess.Popen(
                    [
                        "arecord",
                        "-q",
                        "-D",
                        self.device,
                        "-t",
                        "raw",
                        "-f",
                        "S16_LE",
                        "-r",
                        "16000",
                        "-c",
                        "1",
                        "--buffer-time=80000",
                        "--period-time=20000",
                    ],
                    stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL,
                    bufsize=0,
                )
                self.pid = proc.pid
                self.error = ""
                logging.info("M6 continuous capture opened: pid=%s", self.pid)
                partial = bytearray()
                while self.allowed():
                    if not select.select([proc.stdout], [], [], 0.1)[0]:
                        continue
                    chunk = proc.stdout.read(640 - len(partial))
                    if not chunk:
                        raise RuntimeError("Continuous M6 capture stopped")
                    partial.extend(chunk)
                    if len(partial) == 640:
                        with self.condition:
                            pcm = bytes(partial)
                            self.history.append(pcm)
                            if self.handoff is not None:
                                self.handoff.append(pcm)
                            self.frames.append(pcm)
                            self.condition.notify_all()
                        if self.observer:
                            self.observer(pcm)
                        partial.clear()
            except Exception as exc:
                with self.condition:
                    self.error = str(exc)
                    self.condition.notify_all()
                logging.warning("M6 continuous capture: %s", exc)
                time.sleep(0.5)
            finally:
                if proc is not None:
                    if proc.poll() is None:
                        proc.terminate()
                    try:
                        proc.wait(timeout=2)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait()
                    proc.stdout.close()
                self.pid = None
                self.fresh()
