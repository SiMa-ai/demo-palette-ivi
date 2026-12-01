"""Idle-only streaming Hey SiMa detector on CPU, independent of Whisper."""

import collections
import logging
from pathlib import Path
import threading
import time


class DeviceKeyword:
    def __init__(self, directory, active, detected):
        import sherpa_onnx

        root = Path(directory)
        self.detector = sherpa_onnx.KeywordSpotter(
            **{name: str(root / (name + ".onnx")) for name in ("encoder", "decoder", "joiner")},
            tokens=str(root / "tokens.txt"),
            keywords_file=str(root / "keywords.txt"),
            num_threads=1,
            provider="cpu",
            keywords_threshold=0.25,
            keywords_score=1.5,
            num_trailing_blanks=1,
        )
        self.active, self.detected = active, detected
        self.condition = threading.Condition()
        self.queue = collections.deque(maxlen=25)
        self.generation = 0
        threading.Thread(target=self._run, daemon=True, name="m6-idle-keyword").start()

    def feed(self, pcm):
        with self.condition:
            if not self.active():
                self.queue.clear()
                self.generation += 1
                return
            if len(self.queue) == self.queue.maxlen:
                self.queue.clear()
                self.generation += 1
            self.queue.append((time.monotonic(), pcm))
            self.condition.notify()

    def _run(self):
        import numpy as np

        stream = None
        generation = -1
        origin = 0
        while True:
            with self.condition:
                self.condition.wait_for(lambda: self.queue)
                captured, pcm = self.queue.popleft()
                if generation != self.generation or stream is None:
                    stream = self.detector.create_stream()
                    generation = self.generation
                    origin = captured - 0.02
            if not self.active() or time.monotonic() - captured > 0.5:
                stream = None
                continue
            try:
                stream.accept_waveform(
                    16000, np.frombuffer(pcm, dtype="<i2").astype(np.float32) / 32768
                )
                while self.detector.is_ready(stream):
                    self.detector.decode_stream(stream)
                result = self.detector.keyword_spotter.get_result(stream)
                if result.keyword.strip():
                    stamps = result.timestamps
                    # Tokens mark phoneme onsets. Retain audio after the final
                    # phoneme plus 80ms, including commands spoken without a pause.
                    end = origin + stamps[-1] + 0.08 if stamps else captured
                    self.detected(end)
                    stream = None
            except Exception:
                logging.exception("M6 idle keyword detection failed")
                stream = None
