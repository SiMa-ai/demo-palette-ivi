"""Persistent, offline Piper voice. No model downloads or APK speech services."""

import io
from pathlib import Path
import threading
import wave
import logging
from collections import OrderedDict
from .errors import ServiceError


class PiperSpeech:
    VOICE_FILES = {
        "ljspeech": ("en_US-ljspeech-medium.onnx", "LJ Speech · US English"),
        "cori": ("en_GB-cori-medium.onnx", "Cori · British English"),
        "alba": ("en_GB-alba-medium.onnx", "Alba · Scottish English"),
        "jenny": ("en_GB-jenny_dioco-medium.onnx", "Jenny (Dioco) · Irish English"),
    }

    def __init__(self, model_path, loader=None):
        self.model_path = model_path
        self.loader = loader
        self.voice = None
        self.lock = threading.Lock()
        self.voices = {}

    def available_voices(self):
        result = [{"id": "default", "name": "Kristin · US English"}] if self.model_path else []
        if self.model_path:
            for voice_id, (filename, label) in self.VOICE_FILES.items():
                path = Path(self.model_path).parent / filename
                if path.is_file() and Path(str(path) + ".json").is_file():
                    result.append({"id": voice_id, "name": label})
        return result

    def synthesize(self, text, voice_id="default", speed=1.0, style="Natural"):
        if not self.model_path:
            raise ServiceError(
                "Local speech is disabled; set NEATRIDE_PIPER_MODEL to a local ONNX voice", 503
            )
        if not self.lock.acquire(blocking=False):
            raise ServiceError("Speech synthesis is busy; retry after the current sentence", 409)
        try:
            if voice_id not in {v["id"] for v in self.available_voices()}:
                raise ServiceError("Voice is not installed on this server", 400)
            selected = self.voices.get(voice_id)
            if selected is None:
                path = (
                    Path(self.model_path)
                    if voice_id == "default"
                    else Path(self.model_path).parent / self.VOICE_FILES[voice_id][0]
                )
                if not path.is_file() or not Path(str(path) + ".json").is_file():
                    raise ServiceError(
                        "Piper voice requires a local .onnx file and matching .onnx.json", 503
                    )
                if self.loader is None:
                    from piper import PiperVoice

                    self.loader = PiperVoice.load
                selected = self.loader(str(path), use_cuda=False)
                self.voices[voice_id] = selected
                if voice_id == "default":
                    self.voice = selected
            output = io.BytesIO()
            with wave.open(output, "wb") as wav:
                if speed == 1.0 and style == "Natural":
                    selected.synthesize_wav(text, wav)
                else:
                    from piper.config import SynthesisConfig

                    pace = {"Natural": 1.0, "Relaxed": 0.88, "Brisk": 1.12}[style] * speed
                    selected.synthesize_wav(
                        text, wav, syn_config=SynthesisConfig(length_scale=1.0 / pace)
                    )
            return output.getvalue()
        except ServiceError:
            raise
        except Exception as exc:
            raise ServiceError(
                "Local Piper synthesis failed; check the installed voice and runtime", 503
            ) from exc
        finally:
            self.lock.release()


class KokoroSpeech:
    """Loopback Kokoro service with explicit Piper voices retained for comparison."""

    def __init__(self, url, piper, requester=None):
        import requests

        self.url = url.rstrip("/")
        self.piper = piper
        self.requester = requester or requests.post
        # Exact audio reuse only: never cache model decisions or vehicle state.
        self.cache = OrderedDict()
        self.cache_bytes = 0
        self.cache_limit = 8 * 1024 * 1024
        self.cache_lock = threading.Lock()

    def available_voices(self):
        return [
            dict(id="default", name="Bella · Kokoro · US English"),
            dict(id="af_bella", name="Bella · Kokoro · US English"),
            dict(id="af_heart", name="Heart · Kokoro · US English"),
        ] + [v for v in self.piper.available_voices() if v["id"] != "default"]

    @staticmethod
    def uses_mla(voice):
        return voice in ("default", "af_bella", "af_heart")

    def synthesize(self, text, voice_id="default", speed=1.0, style="Natural"):
        if not self.uses_mla(voice_id):
            return self.piper.synthesize(text, voice_id, speed, style)
        pace = {"Natural": 1.0, "Relaxed": 0.88, "Brisk": 1.12}[style] * speed
        key = (text, "af_bella" if voice_id == "default" else voice_id, pace)
        with self.cache_lock:
            cached = self.cache.get(key)
            if cached is not None:
                self.cache.move_to_end(key)
                logging.info("Kokoro audio cache: hit chars=%d bytes=%d", len(text), len(cached))
                return cached
        try:
            response = self.requester(
                self.url + "/v1/audio/speech",
                json=dict(
                    model="kokoro",
                    input=text,
                    voice="af_bella" if voice_id == "default" else voice_id,
                    speed=pace,
                    response_format="wav",
                ),
                timeout=(3, 45),
            )
            if response.status_code == 409:
                raise ServiceError("Kokoro is busy; retry after the current sentence", 409)
            response.raise_for_status()
            # Reject server error payloads before forwarding bytes to the speaker.
            with wave.open(io.BytesIO(response.content), "rb") as wav:
                if wav.getnchannels() != 1 or wav.getsampwidth() != 2:
                    raise ValueError("Expected mono PCM16 Kokoro audio")
            audio = response.content
            with self.cache_lock:
                if len(audio) <= self.cache_limit:
                    previous = self.cache.pop(key, None)
                    if previous is not None:
                        self.cache_bytes -= len(previous)
                    self.cache[key] = audio
                    self.cache_bytes += len(audio)
                    while self.cache_bytes > self.cache_limit or len(self.cache) > 32:
                        _, removed = self.cache.popitem(last=False)
                        self.cache_bytes -= len(removed)
            logging.info("Kokoro audio cache: miss chars=%d", len(text))
            return audio
        except ServiceError:
            raise
        except Exception as exc:
            raise ServiceError(
                "Kokoro synthesis failed; check the local speech service", 503
            ) from exc
