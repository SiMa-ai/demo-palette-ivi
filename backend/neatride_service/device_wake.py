"""CPU-only speech interruption monitor; never blocks the USB reader or uses the MLA."""

import collections
import logging
from pathlib import Path
import threading
import time


class DeviceWake:
    def __init__(self, directory, active, detected):
        import sherpa_onnx

        root = Path(directory)
        config = sherpa_onnx.VadModelConfig()
        config.silero_vad.model = str(root / "silero_vad.onnx")
        config.silero_vad.threshold = 0.65
        config.silero_vad.min_speech_duration = 0.25
        config.silero_vad.min_silence_duration = 0.5
        config.sample_rate = 16000
        config.num_threads = 1
        self.detector = sherpa_onnx.VoiceActivityDetector(config, buffer_size_in_seconds=2)
        self.active, self.detected = active, detected
        self.condition = threading.Condition()
        self.queue = collections.deque(maxlen=25)
        self.generation = 0
        threading.Thread(target=self._run, daemon=True, name="m6-barge-vad").start()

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

        self.detector.reset()
        generation = -1
        while True:
            with self.condition:
                self.condition.wait_for(lambda: self.queue)
                captured, pcm = self.queue.popleft()
                if generation != self.generation:
                    self.detector.reset()
                    generation = self.generation
            if not self.active() or time.monotonic() - captured > 0.5:
                self.detector.reset()
                continue
            try:
                self.detector.accept_waveform(
                    np.frombuffer(pcm, dtype="<i2").astype(np.float32) / 32768
                )
                if self.detector.is_speech_detected():
                    self.detected()
                    self.detector.reset()
                while not self.detector.empty():
                    self.detector.pop()
            except Exception:
                logging.exception("M6 speech interruption detector failed")
                self.detector.reset()
