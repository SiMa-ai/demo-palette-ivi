import sys
import time
import threading
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch


class DeviceKeywordTest(unittest.TestCase):
    def test_single_result_read_preserves_keyword_timestamps(self):
        from neatride_service.device_keyword import DeviceKeyword

        sherpa = Mock()
        detector = sherpa.KeywordSpotter.return_value
        detector.is_ready.return_value = False
        detector.keyword_spotter.get_result.return_value = SimpleNamespace(
            keyword="HEY_SIMA", timestamps=[0.0]
        )
        active = [True]
        ends = []
        done = threading.Event()

        def detected(end):
            ends.append(end)
            active[0] = False
            done.set()

        with patch.dict(sys.modules, {"sherpa_onnx": sherpa}):
            wake = DeviceKeyword("/test", lambda: active[0], detected)
        before = time.monotonic()
        wake.feed(bytes(640))
        self.assertTrue(done.wait(2))
        self.assertGreaterEqual(ends[0], before + 0.059)
        detector.keyword_spotter.get_result.assert_called_once()
        detector.get_result.assert_not_called()
        detector.timestamps.assert_not_called()

    def test_idle_disabled_drops_audio_without_decoding(self):
        from neatride_service.device_keyword import DeviceKeyword

        sherpa = Mock()
        with patch.dict(sys.modules, {"sherpa_onnx": sherpa}), patch("threading.Thread.start"):
            wake = DeviceKeyword("/test", lambda: False, Mock())
        wake.feed(bytes(640))
        self.assertEqual(len(wake.queue), 0)
        sherpa.KeywordSpotter.return_value.decode_stream.assert_not_called()
