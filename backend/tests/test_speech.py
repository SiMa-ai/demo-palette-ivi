"""Offline speech contract tests; no downloaded models or accelerator required."""

import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock
import wave

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from neatride_service.app import create_app
from neatride_service.config import Config
from neatride_service.errors import ServiceError
from neatride_service.speech import PiperSpeech


class SpeechTests(unittest.TestCase):
    def test_voice_reused_and_wav_keeps_model_sample_rate(self):
        voice = Mock()

        def synthesize(text, output):
            output.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
            output.writeframes(b"\0\0" * 160)

        voice.synthesize_wav.side_effect = synthesize
        loader = Mock(return_value=voice)
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "voice.onnx"
            path.touch()
            Path(str(path) + ".json").write_text("{}")
            speech = PiperSpeech(str(path), loader)
            for _ in range(2):
                with wave.open(io.BytesIO(speech.synthesize("Hello")), "rb") as audio:
                    self.assertEqual(audio.getframerate(), 16000)
                    self.assertEqual(audio.getnframes(), 160)
            loader.assert_called_once_with(str(path), use_cuda=False)
            speech.lock.acquire()
            try:
                with self.assertRaises(ServiceError) as error:
                    speech.synthesize("Busy")
                self.assertEqual(error.exception.status, 409)
            finally:
                speech.lock.release()

    def test_routes_and_validation(self):
        speech = Mock()
        speech.synthesize.return_value = b"RIFFtest"
        client = create_app(Config(), client=Mock(), camera=Mock(), speech=speech).test_client()
        for data in (
            {},
            {"input": ""},
            {"input": "x" * 2001},
            {"input": "hi", "response_format": "mp3"},
            {"input": "hi", "voice": "other"},
            {"input": "hi", "speed": 0},
            {"input": "hi", "speed": True},
            {"input": "hi", "style": "angry"},
        ):
            self.assertEqual(client.post("/v1/audio/speech", json=data).status_code, 400)
        speech.synthesize.assert_not_called()
        result = client.post("/v1/audio/speech", json={"input": " Hello "})
        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.mimetype, "audio/wav")
        self.assertIn("X-Synthesis-Ms", result.headers)
        speech.synthesize.assert_called_once_with("Hello")

    def test_delivery_parameters_are_forwarded(self):
        speech = Mock()
        speech.synthesize.return_value = b"RIFFtest"
        client = create_app(Config(), client=Mock(), camera=Mock(), speech=speech).test_client()
        response = client.post(
            "/v1/audio/speech",
            json={"input": "Hello", "voice": "ljspeech", "speed": 1.1, "style": "Relaxed"},
        )
        self.assertEqual(response.status_code, 200)
        speech.synthesize.assert_called_once_with("Hello", "ljspeech", 1.1, "Relaxed")

    def test_catalog_only_lists_installed_voices(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for voice_id, (filename, label) in PiperSpeech.VOICE_FILES.items():
                (root / filename).touch()
                (root / (filename + ".json")).write_text("{}")
            speech = PiperSpeech(str(root / "default.onnx"))
            self.assertEqual(
                {v["id"] for v in speech.available_voices()}, {"default", *PiperSpeech.VOICE_FILES}
            )
            (root / "en_GB-alba-medium.onnx.json").unlink()
            self.assertNotIn("alba", {v["id"] for v in speech.available_voices()})

    def test_disabled_and_missing_voice(self):
        for path in ("", "/missing/voice.onnx"):
            client = create_app(
                Config(piper_model=path), client=Mock(), camera=Mock()
            ).test_client()
            self.assertEqual(client.post("/audio/speech", json={"input": "Hello"}).status_code, 503)


if __name__ == "__main__":
    unittest.main()


class KokoroTests(unittest.TestCase):
    def backend(self):
        from neatride_service.speech import KokoroSpeech

        output = io.BytesIO()
        with wave.open(output, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(24000)
            w.writeframes(b"\0" * 480)
        request = Mock()
        request.return_value.status_code = 200
        request.return_value.content = output.getvalue()
        piper = Mock()
        piper.available_voices.return_value = [
            dict(id="default", name="Kristin"),
            dict(id="cori", name="Cori"),
        ]
        return KokoroSpeech("http://127.0.0.1:8089", piper, request), request, piper

    def test_bella_default_and_piper_remains_explicit(self):
        speech, request, piper = self.backend()
        speech.synthesize("Hello")
        self.assertEqual(request.call_args.kwargs["json"]["voice"], "af_bella")
        self.assertEqual(request.call_args.kwargs["json"]["response_format"], "wav")
        speech.synthesize("Hello", "cori", 1, "Natural")
        piper.synthesize.assert_called_once_with("Hello", "cori", 1, "Natural")
        self.assertEqual(
            {v["id"] for v in speech.available_voices()},
            {"default", "af_bella", "af_heart", "cori"},
        )

    def test_kokoro_reserves_and_releases_inference_device(self):
        speech, request, _ = self.backend()
        app = create_app(Config(), client=Mock(), camera=Mock(), speech=speech)
        coordinator = app.extensions["neatride"]

        def generate(*args, **kwargs):
            self.assertIsNotNone(coordinator.active)
            return request.return_value

        request.side_effect = generate
        result = app.test_client().post(
            "/v1/audio/speech", json=dict(input="Hello", model="auto", voice="af_bella")
        )
        self.assertEqual(result.status_code, 200)
        self.assertIsNone(coordinator.active)
        request.side_effect = RuntimeError("offline")
        result = app.test_client().post(
            "/v1/audio/speech", json=dict(input="Uncached reply", voice="af_bella")
        )
        self.assertEqual(result.status_code, 503)
        self.assertIsNone(coordinator.active)

    def test_exact_audio_cache_and_delivery_settings(self):
        speech, request, _ = self.backend()
        first = speech.synthesize("Temperature is 72 degrees.")
        self.assertEqual(speech.synthesize("Temperature is 72 degrees.", "af_bella"), first)
        self.assertEqual(request.call_count, 1)
        for text, voice, speed, style in [
            ("Temperature is 73 degrees.", "af_bella", 1, "Natural"),
            ("Temperature is 72 degrees.", "af_heart", 1, "Natural"),
            ("Temperature is 72 degrees.", "af_bella", 1.1, "Natural"),
            ("Temperature is 72 degrees.", "af_bella", 1, "Relaxed"),
        ]:
            speech.synthesize(text, voice, speed, style)
        self.assertEqual(request.call_count, 5)
        speech.cache_limit = len(first)
        speech.synthesize("Another reply")
        self.assertLessEqual(speech.cache_bytes, speech.cache_limit)
        speech.synthesize("Temperature is 72 degrees.")
        self.assertEqual(request.call_count, 7)
