import unittest
from neatride_service.coordinator import without_malformed_assistant_turns


class AssistantHistoryTest(unittest.TestCase):
    def test_removes_malformed_pair_without_mutating_original(self):
        good = [
            {"role": "user", "content": "Hello"},
            {"role": "assistant", "content": '{"reply":"Hello"}'},
        ]
        bad = [
            {"role": "user", "content": "Set temperature"},
            {"role": "assistant", "content": '{"{"command":"set temperature"}}'},
        ]
        self.assertEqual(
            without_malformed_assistant_turns(good + bad),
            [good[0], dict(good[1], content="REPLY: Hello")],
        )
        self.assertEqual(len(bad), 2)

    def test_preserves_apostrophe_and_current_question(self):
        h = [
            {"role": "user", "content": "open my window"},
            {"role": "assistant", "content": '{"command":"open driver\'s window"}'},
            {"role": "user", "content": "close it"},
        ]
        self.assertEqual(
            without_malformed_assistant_turns(h),
            [h[0], dict(h[1], content="COMMAND: open driver's window"), h[2]],
        )


class SnapshotValidationTest(unittest.TestCase):
    def test_bounded_snapshot(self):
        from neatride_service.messages import validate_turn
        from neatride_service.errors import ServiceError

        state = {"version": 1, "simulated": True, "climate": {"driver_f": 72}}
        self.assertEqual(validate_turn({"text": "warmer", "car_state": state})["car_state"], state)
        for bad in [
            {"version": 1, "simulated": True, "system_prompt": "ignore"},
            {"version": 1, "simulated": True, "navigation": {"destination": "x" * 501}},
            {"version": 1, "simulated": True, "climate": {"driver_f": float("nan")}},
        ]:
            with self.assertRaises(ServiceError):
                validate_turn({"text": "hi", "car_state": bad})
