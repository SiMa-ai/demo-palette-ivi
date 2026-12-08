import json
import unittest
from neatride_service.assistant_protocol import AssistantStream, canonical
from neatride_service.coordinator import without_malformed_assistant_turns


class ProtocolTests(unittest.TestCase):
    def stream(self, text, reason="stop"):
        stream = AssistantStream()
        out = "".join(stream.push(c) for c in text) + stream.finish(reason)
        return json.loads(out), stream

    def test_reply_stream_escapes_quotes_unicode_and_newlines(self):
        raw = 'REPLY: It says "hello".\nCafé \\ exit.'
        result, stream = self.stream(raw)
        self.assertEqual(result, {"reply": raw[7:]})
        self.assertTrue(stream.valid)

    def test_nested_protocol_never_reaches_spoken_reply(self):
        for raw in [
            "REPLY: {reply: sorry}",
            "REPLY: ```json",
            "REPLY: COMMAND: open trunk",
            "REPLY: REPLY: sorry",
            '{"reply":"{reply: sorry}"}',
        ]:
            result, stream = self.stream(raw)
            self.assertNotIn("{", result["reply"])
            self.assertFalse(stream.valid)

    def test_command_only_published_at_completion(self):
        stream = AssistantStream()
        self.assertEqual(stream.push("COMMAND: turn on fog lights"), "")
        self.assertEqual(json.loads(stream.finish()), {"command": "turn on fog lights"})

    def test_invalid_or_truncated_actions_never_execute(self):
        for text in [
            "COMMAND:",
            "COMMAND: open trunk\nCOMMAND: open port",
            '{"comands":"open trunk"}',
            '{"command":"open trunk","reply":"done"}',
            '{"command":42}',
            "open trunk",
            '{"{"command":"open trunk"}',
        ]:
            result, stream = self.stream(text)
            self.assertNotIn("command", result)
            self.assertFalse(stream.valid)
        result, stream = self.stream("COMMAND: open trunk", "length")
        self.assertNotIn("command", result)
        self.assertFalse(stream.valid)

    def test_legacy_valid_json_and_canonical_history(self):
        result, stream = self.stream('{"command":"turn on high beams"}')
        self.assertEqual(result, {"command": "turn on high beams"})
        self.assertEqual(canonical(json.dumps(result)), "COMMAND: turn on high beams")
        history = [
            {"role": "user", "content": "lights"},
            {"role": "assistant", "content": '{"comands":"lights"}'},
        ]
        self.assertEqual(without_malformed_assistant_turns(history), [])

    def test_streaming_reply_does_not_wait_for_end(self):
        stream = AssistantStream()
        self.assertEqual(stream.push("REP"), "")
        self.assertEqual(stream.push("LY: Hello."), '{"reply":"Hello.')

    def test_prefilled_json_keeps_model_choice_and_rejects_truncation(self):
        for key, value in [("command", "open lights screen"), ("reply", "Which window?")]:
            stream = AssistantStream('{"')
            stream.push(json.dumps({key: value})[2:])
            self.assertEqual(json.loads(stream.finish()), {key: value})
            self.assertTrue(stream.valid)
        stream = AssistantStream('{"')
        stream.push('command":"open trunk"}')
        self.assertNotIn("command", json.loads(stream.finish("length")))

    def test_explicit_health_reference_uses_snapshot_without_reinterpreting_command(self):
        from neatride_service.assistant_protocol import render_state_reference

        state = {"health": {"needs_attention": ["Washer fluid is low.", "Inspect the tires."]}}
        for text in (
            "health.needs_attention",
            "I have the following attention items: health.needs_attention",
        ):
            self.assertEqual(
                json.loads(render_state_reference(json.dumps({"reply": text}), state))["reply"],
                "Washer fluid is low. Inspect the tires.",
            )
        command = '{"command":"open status screen"}'
        self.assertEqual(render_state_reference(command, state), command)
        unrelated = '{"reply":"Your battery is charged."}'
        self.assertEqual(render_state_reference(unrelated, state), unrelated)
        self.assertIn(
            "don't have",
            json.loads(render_state_reference('{"reply":"health.needs_attention"}', {}))["reply"],
        )

    def test_embedded_status_references_are_spoken_values_not_paths(self):
        from neatride_service.assistant_protocol import render_state_reference

        state = {
            "health": {
                "needs_attention": ["Washer fluid is low.", "Inspect the tires."],
                "tire_pressure_psi": dict(
                    driver_front=35.5, passenger_front=35.5, driver_rear=36, passenger_rear=36
                ),
            }
        }

        def render(text):
            return json.loads(render_state_reference(json.dumps({"reply": text}), state))["reply"]

        self.assertEqual(
            render("The current tire pressure status is: health.tire_pressure_psi"),
            "The current tire pressure status is: Front tires: 35.5 PSI; rear tires: 36 PSI",
        )
        self.assertNotIn("health.", render("Please check health.needs_attention."))
        self.assertEqual(
            render(
                "The current car status indicates: health.needs_attention are available. Specific items are: health.needs_attention"
            ),
            "Washer fluid is low. Inspect the tires.",
        )
        self.assertIn(
            "Battery is 78%", render("Battery is 78%. Please check health.needs_attention.")
        )
        state["health"]["tire_pressure_psi"]["driver_front"] = 0
        self.assertIn("Driver front: 0 PSI", render("health.tire_pressure"))
        state["health"]["tire_pressure_psi"]["driver_front"] = None
        self.assertIn("unavailable", render("health.tire_pressure_psi"))
        self.assertNotIn("health.", render("health.unknown_field"))
