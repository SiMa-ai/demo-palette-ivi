import socket
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
from neatride_service.sample_camera import ImageServer, ImageSource, image_nv12


class SourceTests(unittest.TestCase):
    def test_cached_image_and_atomic_replacement(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "current.jpg"
            path.write_bytes(b"first")
            with patch(
                "neatride_service.sample_camera.image_nv12",
                side_effect=[b"old", b"new", ValueError("bad image")],
            ) as encode:
                source = ImageSource(path, 640, 480)
                self.assertEqual(source.get(), b"old")
                self.assertEqual(encode.call_count, 1)
                replacement = Path(directory) / "next.jpg"
                replacement.write_bytes(b"second")
                replacement.replace(path)
                self.assertEqual(source.get(), b"new")
                path.write_bytes(b"corrupt file")
                self.assertEqual(source.get(), b"new")
                self.assertEqual(source.get(), b"new")
                self.assertEqual(encode.call_count, 3)

    def test_two_clients_receive_complete_nv12_frames(self):
        class Source:
            def get(self):
                return b"abcdef"

        server = ImageServer(("127.0.0.1", 0), Source(), 30)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            for _ in range(2):
                with socket.create_connection(server.server_address, timeout=1) as client:
                    received = b""
                    while len(received) < 12:
                        received += client.recv(12 - len(received))
                    self.assertEqual(received, b"abcdefabcdef")
        finally:
            server.shutdown()
            server.server_close()
            thread.join(1)

    def test_actual_image_conversion_and_letterboxing(self):
        import cv2
        import numpy as np

        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "test.png"
            image = np.zeros((8, 16, 3), dtype=np.uint8)
            image[:, :, 2] = 255
            self.assertTrue(cv2.imwrite(str(path), image))
            raw = image_nv12(path, 16, 16)
            self.assertEqual(len(raw), 16 * 16 * 3 // 2)
            decoded = cv2.cvtColor(
                np.frombuffer(raw, np.uint8).reshape(24, 16), cv2.COLOR_YUV2BGR_NV12
            )
            self.assertGreater(int(decoded[8, 8, 2]), 240)
            self.assertLess(int(decoded[8, 8, 0]), 15)
            self.assertLess(int(decoded[0, 0].max()), 15)
