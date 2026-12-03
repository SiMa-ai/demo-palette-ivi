import json
import unittest
from unittest.mock import Mock
from neatride_service.app import create_app
from neatride_service.config import Config
from test_neatride_service import FakeNeat


class StatusDeliveryTests(unittest.TestCase):
    def test_model_selected_field_is_resolved_before_delivery_and_history(self):
        class Model(FakeNeat):
            def events(self, messages, options, cancelled):
                self.sent.append((messages, options))
                yield (
                    "text",
                    'reply":"The current tire pressure status is: health.tire_pressure_psi"}',
                )
                yield "finish", "stop"

        model = Model()
        camera = Mock()
        camera.status.return_value = {}
        app = create_app(
            Config(assistant_json_prefill=True, compact_assistant_context=True), model, camera
        )
        self.addCleanup(app.extensions["neatride"].close)
        client = app.test_client()
        for pressure in (35, 32):
            response = client.post(
                "/api/turns",
                json={
                    "text": "What is my tire pressure?",
                    "stream": False,
                    "car_state": {
                        "version": 1,
                        "simulated": True,
                        "health": {
                            "tire_pressure_psi": dict(
                                driver_front=pressure,
                                passenger_front=pressure,
                                driver_rear=36,
                                passenger_rear=36,
                            )
                        },
                    },
                },
            )
            self.assertEqual(response.status_code, 200)
            content = json.loads(response.json["choices"][0]["message"]["content"])["reply"]
            self.assertNotIn("health.", content)
            self.assertIn(f"Front tires: {pressure} PSI", content)
            active = app.extensions["neatride"].active
            if active:
                active.done.wait(2)
        self.assertEqual(len(model.sent), 2)  # No phrase-to-answer shortcut.
        prior = [m["content"] for m in model.sent[-1][0] if m["role"] == "assistant"]
        self.assertTrue(prior)
        self.assertNotIn("health.", str(prior))
