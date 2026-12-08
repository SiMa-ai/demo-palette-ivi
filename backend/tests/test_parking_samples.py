"""Sample selection uses real model coordination and never leaks reference labels."""

import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
from test_neatride_service import FakeNeat
from neatride_service.app import create_app
from neatride_service.config import Config


class ParkingSamplesTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        (root / "image.jpg").write_bytes(b"test-jpeg")
        (root / "cases.json").write_text(
            json.dumps(
                [
                    dict(
                        image="image.jpg",
                        image_sha256=hashlib.sha256(b"test-jpeg").hexdigest(),
                        reference="SECRET LABEL",
                    )
                ]
            )
        )
        self.neat = FakeNeat()
        with patch.dict(os.environ, NEATRIDE_PARKING_SAMPLES=str(root)):
            self.app = create_app(Config(adapter="parking_assist"), self.neat, Mock())
        self.service = self.app.extensions["neatride"]
        self.addCleanup(self.service.close)
        self.http = self.app.test_client()
        self.sid = self.http.post("/api/sessions").json["session_id"]
        self.headers = {"X-NeatRide-Session": self.sid}

    def select(self, adapter=True):
        return self.http.post(
            "/api/parking/sample", json={"id": "0", "adapter": adapter}, headers=self.headers
        )

    def test_comparison_same_input_no_labels(self):
        catalog = self.http.get("/api/parking/samples", headers=self.headers)
        self.assertNotIn("SECRET", catalog.get_data(as_text=True))
        for enabled in (True, False):
            self.assertEqual(self.select(enabled).status_code, 200)
            session = self.service.sessions.get(self.sid)
            self.assertEqual(session.history, [])
            self.assertEqual(session.frame.jpeg, b"test-jpeg")
            response = self.http.post(
                "/api/turns",
                json={"text": "Summarize parking-space occupancy.", "stream": False},
                headers=self.headers,
            )
            self.assertEqual(response.status_code, 200, response.json)
            if self.service.active:
                self.service.active.done.wait(3)
        first, second = [x[0] for x in self.neat.sent]
        self.assertEqual(first, second)
        self.assertIn("parking_assist", self.neat.adapters)
        self.assertIsNone(self.neat.adapters[-1])
        self.assertNotIn("SECRET", json.dumps(first))

    def test_reject_invalid_and_busy(self):
        self.assertEqual(
            self.http.post(
                "/api/parking/sample", json={"id": "../../etc/passwd"}, headers=self.headers
            ).status_code,
            404,
        )
        self.assertEqual(
            self.http.post(
                "/api/parking/sample", json={"id": "0", "adapter": "yes"}, headers=self.headers
            ).status_code,
            400,
        )
        turn = self.service._reserve(self.service.sessions.get(self.sid))
        try:
            self.assertEqual(self.select().status_code, 409)
        finally:
            self.service._release(turn)


if __name__ == "__main__":
    unittest.main()
