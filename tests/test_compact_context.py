import unittest
import json
from unittest.mock import Mock
from neatride_service.compact_context import compact_state, bounded_history
from neatride_service.prompts import ASSISTANT
from neatride_service.app import create_app
from neatride_service.config import Config
from test_neatride_service import FakeNeat


class CompactTests(unittest.TestCase):
    def test_vehicle_subpage_snapshot_is_accepted_and_preserved(self):
        from neatride_service.messages import validate_car_state

        state = {"version": 1, "simulated": True, "screen": "vehicle", "vehicle_section": "Energy"}
        self.assertEqual(
            json.loads(compact_state(validate_car_state(state)))["vehicle_section"], "Energy"
        )

    def test_state_preserves_false_zero_unknown_and_order(self):
        state = {
            "version": 1,
            "simulated": True,
            "climate": {"sync": False, "fan_level": 0},
            "navigation": {
                "destination": None,
                "place_results": [{"number": 4, "name": "Cafe", "latitude": 1, "longitude": 2}],
            },
            "last_vehicle_action": "open front windows",
        }
        packed = json.loads(compact_state(state))
        self.assertEqual(packed["climate"], state["climate"])
        self.assertIsNone(packed["navigation"]["destination"])
        self.assertEqual(packed["navigation"]["place_results"], [{"name": "Cafe", "number": 4}])
        self.assertIn("latitude", state["navigation"]["place_results"][0])

    def test_history_keeps_pairs_and_never_truncates(self):
        h = [{"role": role, "content": str(i)} for i in range(4) for role in ["user", "assistant"]]
        self.assertEqual(bounded_history(h), h[-4:])
        self.assertEqual(bounded_history(h, max_chars=1), [])

    def test_fixed_prompt_fresh_state_and_llm_called_each_turn(self):
        neat = FakeNeat()
        camera = Mock()
        camera.status.return_value = {}
        app = create_app(Config(compact_assistant_context=True), neat, camera)
        self.addCleanup(app.extensions["neatride"].close)
        client = app.test_client()
        sid = client.post("/api/sessions", json={}).json["session_id"]
        headers = {"X-NeatRide-Session": sid}
        for n in range(6):
            r = client.post(
                "/api/turns",
                headers=headers,
                json={
                    "text": "another two degrees warmer",
                    "stream": False,
                    "car_state": {"version": 1, "simulated": True, "climate": {"driver_f": 70 + n}},
                },
            )
            self.assertEqual(r.status_code, 200)
            active = app.extensions["neatride"].active
            if active:
                active.done.wait(2)
            self.assertEqual(neat.sent[-1][1]["temperature"], 0.0)
            self.assertEqual(neat.sent[-1][1]["top_p"], 1.0)
            sent = neat.sent[-1][0]
            self.assertTrue(sent[0]["content"].startswith(ASSISTANT))
            self.assertLessEqual(len(sent), 6)
            text = json.dumps(sent)
            self.assertEqual(text.count("CAR_STATE_JSON:"), 1)
            self.assertIn('"driver_f":' + str(70 + n), sent[0]["content"])
        self.assertEqual(len(neat.sent), 6)

    def test_json_prefill_uses_small_contract_and_keeps_model_command(self):
        class PrefilledNeat(FakeNeat):
            def events(self, messages, options, cancelled):
                self.sent.append((messages, options))
                yield "text", 'command":"open lights screen"}'
                yield "finish", "stop"

        neat = PrefilledNeat()
        camera = Mock()
        camera.status.return_value = {}
        app = create_app(
            Config(
                compact_assistant_context=True,
                assistant_json_prefill=True,
                adapter="parking_occupancy",
            ),
            neat,
            camera,
        )
        self.addCleanup(app.extensions["neatride"].close)
        client = app.test_client()
        self.assertTrue(client.get("/api/state").json["capabilities"]["parking_adapter"])
        self.assertEqual(
            client.get("/api/state").json["capabilities"]["parking_adapter_name"],
            "parking_occupancy",
        )
        r = client.post(
            "/api/turns",
            json={
                "text": "show lights",
                "stream": False,
                "car_state": {"version": 1, "simulated": True, "climate": {"driver_f": 72}},
            },
        )
        self.assertEqual(r.status_code, 200)
        self.assertEqual(
            json.loads(r.json["choices"][0]["message"]["content"]),
            {"command": "open lights screen"},
        )
        self.assertIn("first_response_ms", r.json["metrics"])
        prompt = neat.sent[0][0][0]["content"]
        self.assertIn("NEATRIDE_JSON_V1", prompt)
        self.assertIn('"driver_f":72', prompt)
        # The retained command contract is ~8.3k characters with this state.
        # Bound growth without trimming the validated prompt during a rename.
        self.assertLess(len(prompt), 9000)

        r = client.post(
            "/api/turns",
            json={"text": "now close it", "stream": False, "command_feedback": "unknown menu"},
        )
        self.assertEqual(r.status_code, 200)
        previous = [m["content"] for m in neat.sent[-1][0] if m["role"] == "assistant"]
        self.assertEqual([json.loads(v) for v in previous], [{"command": "open lights screen"}])

        self.assertTrue(r.json["metrics"]["command_repair"])
        self.assertIn("rejected your previous command", neat.sent[-1][0][-1]["content"][0]["text"])
        client.post("/api/turns", json={"text": "next request", "stream": False})
        prior_users = [m for m in neat.sent[-1][0][:-1] if m["role"] == "user"]
        self.assertNotIn("rejected your previous command", json.dumps(prior_users))
