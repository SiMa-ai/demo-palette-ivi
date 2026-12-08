"""Offline tests of the new service; actual routes, threads, queues and TCP sockets."""

import io
import json
from pathlib import Path
import socket
import sys
import threading
import time
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from neatride_service.app import create_app
from neatride_service.camera import Camera, Frame
from neatride_service.config import Config
from neatride_service.errors import ServiceError
from neatride_service.neat_client import NeatClient


class FakeNeat:
    def __init__(self):
        self.sent = []
        self.adapters = []
        self.stops = []
        self.fail_adapter = False
        self.fail_stream = False
        self.block = None
        self.entered = threading.Event()
        self.audio = None

    def models(self):
        return {"data": [{"id": "neatride"}, {"id": "whisper"}]}

    def set_adapter(self, name):
        self.adapters.append(name)
        if self.fail_adapter:
            raise ServiceError("adapter rejected", 502)
        return {"status": "ok", "model": "neatride", "lora": name}

    def events(self, messages, options, cancelled):
        self.sent.append((messages, options))
        self.entered.set()
        if self.block:
            self.block.wait(3)
        if self.fail_stream:
            raise ServiceError("backend failed", 502)
        yield "text", ' {"reply":"'
        yield "text", "END * café"
        yield "text", '"}'
        yield "finish", "length"

    def stop(self, model):
        self.stops.append(model)
        return {"status": "stopping", "cancelled_streams": 1}

    def transcribe(self, audio, filename, language):
        self.audio = (audio, filename, language)
        return {"text": "Explain this picture"}


class AppTests(unittest.TestCase):
    def setUp(self):
        self.neat = FakeNeat()
        self.camera = Mock()
        self.camera.status.return_value = {"connected": False}
        self.frame = Frame("frame1", time.time(), time.monotonic(), b"jpeg")
        self.camera.snapshot.return_value = self.frame
        self.app = create_app(Config(adapter="math", asr_enabled=True), self.neat, self.camera)
        self.client = self.app.test_client()
        self.service = self.app.extensions["neatride"]
        self.addCleanup(self.service.close)

    def chat(self, text="hello", **kwargs):
        return self.client.post(
            "/v1/chat/completions",
            json={"messages": [{"role": "user", "content": text}], "stream": False, **kwargs},
        )

    def settle(self):
        active = self.service.active
        if active:
            self.assertTrue(active.done.wait(2))

    def test_scene_followups_and_retakes_preserve_unrelated_history(self):
        import base64

        self.client.post("/api/mode", json={"mode": "vision"})
        item = self.service.sessions.get()
        unrelated = [
            {"role": "user", "content": "Keep navigating to San Jose; cabin is 72 degrees."},
            {"role": "assistant", "content": "Your trip and cabin settings are unchanged."},
        ]
        item.history = list(unrelated)
        old_questions = []
        for scene in ("A", "B", "C"):
            frame = Frame(scene, time.time(), time.monotonic(), scene.encode())
            self.camera.snapshot.return_value = frame
            # Selecting a frame is the same path used by capture/upload.
            with self.service.lock:
                self.service.pin_frame(item, frame)
            for turn in range(3):
                question = f"Describe detail {turn} of scene {scene}"
                self.assertEqual(self.chat(question, frame_id=scene).status_code, 200)
                self.settle()
                outgoing = self.neat.sent[-1][0]
                images = [
                    part["image_url"]["url"]
                    for message in outgoing
                    if isinstance(message.get("content"), list)
                    for part in message["content"]
                    if part.get("type") == "image_url"
                ]
                self.assertEqual(
                    images, ["data:image/jpeg;base64," + base64.b64encode(scene.encode()).decode()]
                )
                text = json.dumps(outgoing)
                self.assertNotIn("_scene_id", text)
                self.assertIn("Keep navigating to San Jose", text)
                for previous in range(turn):
                    self.assertIn(f"Describe detail {previous} of scene {scene}", text)
                for old in old_questions:
                    self.assertNotIn(old, text)
            old_questions += [f"Describe detail {n} of scene {scene}" for n in range(3)]
            stale = list(item.history)
            self.assertEqual(self.client.delete("/api/camera/frame").status_code, 200)
            self.assertIsNone(item.frame)
            self.assertEqual(item.history, unrelated)
            # Stale tablet history must not bring the old picture/text back.
            if scene == "A":
                self.camera.snapshot.return_value = Frame("B", time.time(), time.monotonic(), b"B")
                stale = [{k: v for k, v in m.items() if k != "_scene_id"} for m in stale]
                response = self.client.post(
                    "/v1/chat/completions",
                    json={
                        "stream": False,
                        "messages": stale + [{"role": "user", "content": "Describe the new scene"}],
                    },
                )
                self.settle()
                self.assertEqual(response.status_code, 200)
                self.assertNotIn("Describe detail 0 of scene A", json.dumps(self.neat.sent[-1][0]))
                self.client.delete("/api/camera/frame")

    def test_direct_frame_replacement_retires_scene_turns(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        self.chat("Describe scene A")
        self.settle()
        item = self.service.sessions.get()
        with self.service.lock:
            self.service.pin_frame(item, Frame("B", time.time(), time.monotonic(), b"B"))
        self.assertEqual(item.history, [])

    def test_health_and_access_restrictions_reach_assistant(self):
        state = {
            "version": 1,
            "simulated": True,
            "health": {
                "tire_pressure_psi": {"driver_front": 35},
                "needs_attention": [
                    "Washer fluid is low; refill it.",
                    "Tire condition requires a visual inspection.",
                ],
            },
            "access": {"can_open_charge_port_or_trunks": False},
            "energy": {"displayed_battery_percent": 78},
        }
        self.assertEqual(self.chat("What needs attention?", car_state=state).status_code, 200)
        self.settle()
        prompt = self.neat.sent[-1][0][0]["content"]
        self.assertIn('"driver_front":35', prompt)
        self.assertIn('"can_open_charge_port_or_trunks":false', prompt)
        self.assertIn("Washer fluid is low", prompt)

    def test_snapshot_is_fresh_and_not_retained_in_history(self):
        for temperature in (70, 74):
            state = {
                "version": 1,
                "simulated": True,
                "climate": {"driver_f": temperature},
                "navigation": {"status": "navigating", "destination": "San Jose"},
            }
            response = self.chat("What is my temperature?", car_state=state)
            self.assertEqual(response.status_code, 200)
            self.settle()
            system = self.neat.sent[-1][0][0]["content"]
            self.assertIn('"driver_f":%s' % temperature, system)
            self.assertIn("San Jose", system)
        self.assertNotIn("CAR_STATE_JSON", json.dumps(self.service.sessions.get().history))
        self.chat("And now?")
        self.settle()
        self.assertNotIn("CAR_STATE_JSON: ", self.neat.sent[-1][0][0]["content"])

    def test_whisper_is_disabled_by_default(self):
        app = create_app(Config(adapter="math"), self.neat, self.camera)
        client = app.test_client()
        try:
            self.assertFalse(client.get("/ready").json["asr_ready"])
            self.assertFalse(client.get("/api/state").json["capabilities"]["asr_enabled"])
            self.assertEqual(client.post("/v1/audio/transcriptions").status_code, 503)
            response = client.post("/upload", data={"audio_data": (io.BytesIO(b"audio"), "q.wav")})
            self.assertEqual(response.status_code, 503)
            self.assertIsNone(self.neat.audio)
        finally:
            app.extensions["neatride"].close()

    def test_driving_limits_model_history_but_preserves_recent_followup(self):
        session = self.service.sessions.get()
        session.history = [
            m
            for i in range(12)
            for m in (
                {"role": "user", "content": "question %s" % i},
                {"role": "assistant", "content": "answer %s" % i},
            )
        ]
        self.chat("What about that destination?")
        self.settle()
        sent = self.neat.sent[-1][0]
        self.assertEqual(len(sent), 10)
        self.assertEqual(sent[1]["content"], "question 8")
        self.assertEqual(sent[-2]["content"], "REPLY: answer 11")
        self.assertEqual(len(session.history), 24)

    def test_driving_history_limit_is_configurable(self):
        with patch.dict("os.environ", {"NEATRIDE_ASSISTANT_HISTORY_TURNS": "6"}):
            self.assertEqual(Config.from_env().assistant_history_turns, 6)
        with self.assertRaises(ValueError):
            Config(assistant_history_turns=0)

    def test_vision_history_is_plain_text_but_wire_reply_stays_json(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        first = self.chat("Describe the scene")
        self.assertEqual(
            json.loads(first.json["choices"][0]["message"]["content"])["reply"], "END * café"
        )
        self.settle()
        self.assertEqual(self.service.sessions.get().history[-1]["content"], "END * café")
        self.chat("What else is visible?")
        self.settle()
        prior = [m["content"] for m in self.neat.sent[-1][0] if m["role"] == "assistant"]
        self.assertEqual(prior, ["END * café"])

    def test_vision_normalizes_tablet_history_without_changing_user_content(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        result = self.client.post(
            "/v1/chat/completions",
            json={
                "stream": False,
                "messages": [
                    {"role": "user", "content": "Describe this"},
                    {"role": "assistant", "content": '{"reply":"A black shirt."}'},
                    {"role": "user", "content": "What color is it?"},
                ],
            },
        )
        self.assertEqual(result.status_code, 200)
        self.settle()
        sent = self.neat.sent[-1][0]
        self.assertEqual(
            next(m["content"] for m in sent if m["role"] == "assistant"), "A black shirt."
        )
        self.assertTrue(
            any(
                m["role"] == "user" and m["content"] == [{"type": "text", "text": "Describe this"}]
                for m in sent
            )
        )

    def test_live_preview_does_not_replace_selected_inference_frame(self):
        selected = self.frame
        self.service.sessions.get().frame = selected
        live = Frame("live-frame", time.time(), time.monotonic(), b"live-jpeg")
        self.camera.snapshot.return_value = live
        response = self.client.get("/api/camera/live")
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.data, b"live-jpeg")
        self.assertEqual(response.headers["X-Frame-ID"], "live-frame")
        self.assertEqual(response.headers["Cache-Control"], "no-store")
        self.assertEqual(self.client.get("/api/camera/frame").data, selected.jpeg)
        self.assertEqual(self.service.sessions.get().frame.id, selected.id)

    def test_mjpeg_stream_preserves_snapshot_and_skips_duplicate_frames(self):
        self.service.sessions.get().frame = self.frame
        a = Frame("a", time.time(), time.monotonic(), b"jpeg-one")
        b = Frame("b", time.time(), time.monotonic(), b"jpeg-two")
        self.camera.snapshot.side_effect = [a, a, b, ServiceError("Camera disconnected", 503)]
        response = self.client.get("/api/camera/stream", buffered=False)
        self.assertEqual(response.status_code, 200)
        self.assertIn("multipart/x-mixed-replace", response.content_type)
        with patch("neatride_service.app.time.sleep"):
            chunks = list(response.response)
        self.assertEqual(len(chunks), 2)
        self.assertIn(b"Content-Length: 8\r\n", chunks[0])
        self.assertTrue(chunks[0].endswith(b"jpeg-one\r\n"))
        self.assertTrue(chunks[1].endswith(b"jpeg-two\r\n"))
        self.assertEqual(self.service.sessions.get().frame.id, self.frame.id)
        response.close()

    def test_live_preview_camera_failure_is_retryable(self):
        self.camera.snapshot.side_effect = ServiceError("No camera connected", 503)
        response = self.client.get("/api/camera/live")
        self.assertEqual(response.status_code, 503)
        self.assertIsNone(self.service.sessions.get().frame)

    def test_plain_chat_and_real_finish_reason(self):
        response = self.chat()
        self.assertEqual(response.status_code, 200)
        choice = response.json["choices"][0]
        self.assertEqual(json.loads(choice["message"]["content"]), {"reply": "END * café"})
        self.assertEqual(choice["finish_reason"], "length")
        self.assertEqual(self.neat.adapters, [None])
        self.settle()
        self.assertFalse(self.service.sessions.get().last_turn["cancelled"])

    def test_mirrored_question_is_available_during_and_after_turn(self):
        self.neat.block = threading.Event()
        turn = self.service.start(self.service.sessions.get(), {"text": "What is on the desk?"})
        self.assertTrue(self.neat.entered.wait(2))
        state = self.client.get("/api/state").json
        self.assertEqual(state["active_request"]["question"], "What is on the desk?")
        other = self.client.post("/api/sessions").json["session_id"]
        self.assertEqual(
            self.client.get("/api/state", headers={"X-NeatRide-Session": other}).json[
                "active_request"
            ]["question"],
            "",
        )
        self.neat.block.set()
        self.assertTrue(turn.done.wait(2))
        self.settle()
        self.assertEqual(
            self.client.get("/api/state").json["last_turn"]["question"], "What is on the desk?"
        )

    def test_stream_preserves_literal_control_words(self):
        response = self.chat(stream=True)
        chunks = [
            json.loads(line[6:])
            for line in response.text.splitlines()
            if line.startswith("data: ") and line != "data: [DONE]"
        ]
        self.assertEqual(
            json.loads("".join(c["choices"][0]["delta"].get("content", "") for c in chunks)),
            {"reply": "END * café"},
        )
        self.assertEqual(chunks[-1]["choices"][0]["finish_reason"], "length")

    def test_mode_and_acknowledged_flag(self):
        self.assertFalse(self.client.get("/api/lora").json["lora"]["known"])
        result = self.client.post("/api/mode", json={"mode": "learning"})
        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.json["lora"]["name"], "math")
        self.assertTrue(result.json["lora"]["enabled"])
        self.neat.fail_adapter = True
        self.assertEqual(self.client.post("/api/mode", json={"mode": "assistant"}).status_code, 502)
        state = self.client.get("/api/state").json
        self.assertEqual(state["mode"], "learning")
        self.assertFalse(state["lora"]["known"])
        self.assertIsNone(state["lora"]["enabled"])

    def test_strict_control_and_browser_share_flow(self):
        self.assertEqual(
            self.client.post(
                "/upload", data={"textchat": "Start homework", "stream": "false"}
            ).status_code,
            200,
        )
        self.settle()
        self.assertEqual(self.client.get("/api/state").json["mode"], "learning")
        self.assertEqual(self.neat.sent, [])
        self.assertEqual(self.chat("Stop homework").status_code, 200)
        self.settle()
        self.neat.adapters.clear()
        self.chat("Do not start homework")
        self.assertEqual(self.neat.adapters, [])

    def test_hint_does_not_bypass_learning(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        self.chat("Solve 2+2. Hint: add pairs")
        self.assertEqual(self.neat.adapters[-1], "math")
        self.assertEqual(self.neat.sent[-1][0][0]["content"], "")

    def test_sessions_reassert_correct_adapter(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        other = self.client.post("/api/sessions").json["session_id"]
        response = self.client.post(
            "/api/turns",
            headers={"X-NeatRide-Session": other},
            json={"text": "hello", "stream": False},
        )
        self.assertEqual(response.status_code, 200)
        self.assertIsNone(self.neat.adapters[-1])
        self.assertEqual(self.service.sessions.get().mode, "learning")
        self.assertEqual(self.service.sessions.get().history, [])

    def test_invalid_requests_have_no_backend_effects(self):
        for payload in (
            None,
            [],
            {},
            {"messages": []},
            {"text": "Hi", "stream": "false"},
            {"text": "Hi", "max_tokens": -1},
            {"messages": [{"role": "user", "content": [None]}]},
        ):
            response = self.client.post(
                "/api/turns", data=json.dumps(payload), content_type="application/json"
            )
            self.assertEqual(response.status_code, 400, payload)
        self.assertEqual(self.neat.adapters, [])
        self.assertEqual(self.client.post("/api/mode", json={"mode": []}).status_code, 400)

    def test_camera_snapshot_and_frame_pinning(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        snap = self.client.post("/api/camera/snapshot", json={})
        self.assertEqual(snap.json["frame_id"], "frame1")
        self.assertEqual(self.client.get("/api/camera/frame").data, b"jpeg")
        response = self.client.post(
            "/api/turns", json={"text": "what is this?", "frame_id": "frame1", "stream": False}
        )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            self.neat.sent[-1][0][-1]["content"][-1]["image_url"]["url"],
            "data:image/jpeg;base64,anBlZw==",
        )
        self.settle()
        self.assertEqual(
            self.client.post(
                "/api/turns", json={"text": "what?", "frame_id": "other", "stream": False}
            ).status_code,
            409,
        )

    def test_whisper_upload_before_chat_uses_pinned_frame(self):
        response = self.client.post(
            "/upload",
            data={
                "audio_data": (io.BytesIO(b"audio"), "q.wav"),
                "use_camera": "true",
                "stream": "false",
            },
        )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(self.neat.audio, (b"audio", "q.wav", "auto"))
        self.assertEqual(self.neat.sent[-1][0][-1]["content"][0]["text"], "Explain this picture")
        self.camera.snapshot.assert_called_once()

    def test_standalone_asr_and_missing_file(self):
        self.assertEqual(self.client.post("/v1/audio/transcriptions").status_code, 400)
        response = self.client.post(
            "/v1/audio/transcriptions", data={"file": (io.BytesIO(b"a"), "a.wav"), "language": "en"}
        )
        self.assertEqual(response.json["text"], "Explain this picture")
        self.assertEqual(self.neat.sent, [])

    def test_backend_errors_in_both_modes(self):
        self.neat.fail_stream = True
        self.assertEqual(self.chat().status_code, 502)
        self.settle()
        response = self.chat(stream=True)
        self.assertIn("backend failed", response.text)
        self.assertNotIn('"finish_reason": "stop"', response.text)

    def test_cancellation_retains_lease_and_checks_owner(self):
        self.neat.block = threading.Event()
        item = self.service.sessions.get()
        turn = self.service.start(item, {"text": "hello"})
        self.assertTrue(self.neat.entered.wait(1))
        other = self.client.post("/api/sessions").json["session_id"]
        response = self.client.post("/stop", headers={"X-NeatRide-Session": other}, json={})
        self.assertEqual(response.status_code, 409)
        self.assertEqual(self.client.post("/stop", json={"request_id": turn.id}).status_code, 200)
        self.assertEqual(self.chat().status_code, 409)
        self.neat.block.set()
        self.assertTrue(turn.done.wait(2))
        self.assertEqual(item.history, [])
        self.assertEqual(turn.output, "")
        self.assertEqual(self.neat.stops, ["neatride"])

    def test_delayed_stop_cannot_cancel_a_subsequent_turn(self):
        self.neat.block = threading.Event()
        stop_started, stop_release = threading.Event(), threading.Event()

        def slow_stop(model):
            stop_started.set()
            stop_release.wait(2)

        self.neat.stop = slow_stop
        item = self.service.sessions.get()
        turn = self.service.start(item, {"text": "hello"})
        self.assertTrue(self.neat.entered.wait(1))
        cancel_thread = threading.Thread(target=self.service.cancel, args=(item, turn.id))
        cancel_thread.start()
        try:
            self.assertTrue(stop_started.wait(1))
            self.neat.block.set()
            turn.thread.join(1)
            self.assertTrue(turn.worker_done)
            self.assertFalse(turn.done.is_set())
            self.assertEqual(self.chat().status_code, 409)
        finally:
            stop_release.set()
            cancel_thread.join(2)
        self.assertTrue(turn.done.wait(1))

    def test_documented_and_visible_mode_trigger_phrases(self):
        for phrase, expected in [
            ("Help my homework.", "learning"),
            ("Finish my homework!", "assistant"),
            ("Look around", "vision"),
            ("Homework help", "learning"),
            ("Car assistant", "assistant"),
        ]:
            with self.subTest(phrase=phrase):
                response = self.chat("Current User Input: " + phrase)
                self.assertEqual(response.status_code, 200)
                self.settle()
                self.assertEqual(self.client.get("/api/state").json["mode"], expected)
                self.assertEqual(self.neat.adapters[-1], "math" if expected == "learning" else None)
        self.assertEqual(len(self.neat.sent), 0)
        self.camera.snapshot.assert_not_called()

    def test_mode_words_in_ordinary_sentences_do_not_switch(self):
        for phrase in [
            "Do not help my homework",
            'Explain the phrase "look around"',
            "Look around and do my homework",
        ]:
            self.chat(phrase)
            self.settle()
            self.assertEqual(self.client.get("/api/state").json["mode"], "assistant")
        self.assertEqual(len(self.neat.sent), 3)

    def test_back_restores_previous_task_and_failed_switch_does_not_change_it(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        self.chat("switch to look around")
        self.settle()
        state = self.client.get("/api/state").json
        self.assertEqual((state["mode"], state["previous_mode"]), ("vision", "learning"))
        self.chat("go back")
        self.settle()
        self.assertEqual(self.client.get("/api/state").json["mode"], "learning")
        before = self.client.get("/api/state").json
        self.neat.fail_adapter = True
        self.assertEqual(self.chat("back to driving").status_code, 502)
        self.settle()
        after = self.client.get("/api/state").json
        self.assertEqual(
            (after["mode"], after["previous_mode"]), (before["mode"], before["previous_mode"])
        )

    def test_capture_phrase_gets_fresh_frame_without_calling_model(self):
        self.service.sessions.get().frame = Frame("old", time.time(), time.monotonic(), b"old")
        response = self.chat("Please take a picture", frame_id="old")
        self.settle()
        self.assertEqual(response.status_code, 200)
        self.camera.snapshot.assert_called_once()
        self.assertEqual(self.service.sessions.get().frame.id, self.frame.id)
        self.assertIn(
            "Picture captured",
            json.loads(response.json["choices"][0]["message"]["content"])["reply"],
        )
        self.assertEqual(self.neat.sent, [])

    def test_visual_question_switches_captures_and_returns_speech_reply(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        response = self.chat("What can you see?")
        self.settle()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(self.client.get("/api/state").json["mode"], "vision")
        self.assertIsNone(self.neat.adapters[-1])
        self.camera.snapshot.assert_called_once()
        self.assertEqual(
            json.loads(response.json["choices"][0]["message"]["content"]), {"reply": "END * café"}
        )
        self.assertEqual(self.neat.sent[-1][0][-1]["content"][-1]["type"], "image_url")

    def test_response_timings_include_parse_and_capture_ack(self):
        response = self.chat("Take a picture")
        self.settle()
        self.assertEqual(response.status_code, 200)
        metrics = response.json["metrics"]
        self.assertGreater(metrics["request_bytes"], 0)
        self.assertGreaterEqual(metrics["request_parse_ms"], 0)
        self.assertGreaterEqual(metrics["first_response_ms"], 0)
        self.assertGreaterEqual(metrics["total_ms"], metrics["first_response_ms"])

    @patch("neatride_service.coordinator.time.monotonic", return_value=10.0)
    def test_adapter_cache_avoids_redundant_mutation_and_expires(self, _clock):
        # Cache invalidation must work even near the monotonic clock origin.
        self.chat("hello")
        self.settle()
        self.chat("another question")
        self.settle()
        self.assertEqual(self.neat.adapters, [None])
        self.assertEqual(
            self.client.get("/api/state").json["last_turn"]["metrics"]["adapter_ms"], 0
        )
        self.service._adapter_checked -= 31
        self.chat("third question")
        self.settle()
        self.assertEqual(self.neat.adapters, [None, None])
        self.neat.fail_stream = True
        self.chat("fail")
        self.settle()
        self.neat.fail_stream = False
        self.chat("retry")
        self.settle()
        self.assertEqual(self.neat.adapters, [None, None, None])

    def test_capture_then_followups_then_new_capture(self):
        self.chat("Take a captured image")
        self.settle()
        self.assertEqual(self.client.get("/api/state").json["mode"], "vision")
        self.chat("What do you see?")
        self.settle()
        self.chat("What color is it?")
        self.settle()
        self.assertEqual(self.camera.snapshot.call_count, 1)
        self.assertEqual(self.neat.sent[-1][1]["max_tokens"], 128)
        self.chat("Take a new picture")
        self.settle()
        self.assertEqual(self.camera.snapshot.call_count, 2)
        self.chat("Describe the scene")
        self.settle()
        self.assertEqual(self.camera.snapshot.call_count, 2)

    def test_recapture_retires_previous_scene_image_and_text(self):
        self.chat("What can you see?")
        self.settle()
        self.camera.snapshot.return_value = Frame(
            "new", time.time(), time.monotonic(), b"new scene"
        )
        self.chat("Take a new picture")
        self.settle()
        self.chat("Describe the scene")
        self.settle()
        sent = self.neat.sent[-1][0]
        images = [
            p
            for m in sent
            if isinstance(m["content"], list)
            for p in m["content"]
            if p["type"] == "image_url"
        ]
        self.assertEqual(len(images), 1)
        self.assertTrue(images[0]["image_url"]["url"].endswith("bmV3IHNjZW5l"))
        self.assertNotIn("What can you see?", json.dumps(sent))
        self.assertNotIn("END * café", json.dumps(sent, ensure_ascii=False))
        self.assertEqual(sent[-1]["content"][0]["text"], "Describe the scene")

    def test_capture_with_homework_question_keeps_math_adapter(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        response = self.chat("Take a new picture and solve the equation shown")
        self.settle()
        self.assertEqual(response.status_code, 200)
        self.camera.snapshot.assert_called_once()
        self.assertEqual(self.client.get("/api/state").json["mode"], "learning")
        self.assertEqual(self.neat.adapters[-1], "math")
        self.assertEqual(self.neat.sent[-1][0][-1]["content"][-1]["type"], "image_url")

    def test_visual_reply_is_delivered_before_generation_finishes(self):
        release = threading.Event()

        def describe(*args):
            yield "text", '{"reply":"A chair'
            release.wait(2)
            yield "text", ' and a desk."}'
            yield "finish", "stop"

        self.neat.events = describe
        turn = self.service.start(self.service.sessions.get(), {"text": "What can you see?"})
        try:
            while True:
                event = turn.events.get(timeout=1)
                if event["type"] == "response_delta":
                    break
            self.assertIn("A chair", event["text"])
            self.assertFalse(turn.done.is_set())
        finally:
            release.set()
            self.assertTrue(turn.done.wait(2))
        self.assertEqual(json.loads(turn.output), {"reply": "A chair and a desk."})

    def test_spoken_capture_only_takes_one_frame_after_transcription(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        self.neat.transcribe = Mock(return_value={"text": "Take a new picture"})
        turn = self.service.start(
            self.service.sessions.get(),
            {"text": "", "use_camera": True},
            audio=(b"wav", "a.wav", "auto"),
        )
        self.assertTrue(turn.done.wait(2))
        self.camera.snapshot.assert_called_once()
        self.assertIsNone(turn.error)
        self.assertEqual(self.neat.sent, [])

    def test_idle_reset_clears_context_but_preserves_task(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        self.chat("Solve two plus two")
        self.settle()
        session = self.service.sessions.get()
        session.frame = self.frame
        session.last_activity = time.monotonic() - 601
        state = self.client.get("/api/state").json
        self.assertEqual(state["mode"], "learning")
        self.assertIsNone(state["selected_frame"])
        self.assertIsNone(state["last_turn"])
        self.assertEqual(session.history, [])
        # Even a client-supplied old conversation must not resurrect expired context.
        response = self.client.post(
            "/v1/chat/completions",
            json={
                "stream": False,
                "messages": [
                    {"role": "user", "content": "old problem"},
                    {"role": "assistant", "content": "old answer"},
                    {"role": "user", "content": "new question"},
                ],
            },
        )
        self.settle()
        self.assertEqual(response.status_code, 200)
        self.assertEqual([m["role"] for m in self.neat.sent[-1][0]], ["system", "user"])
        self.client.post(
            "/v1/chat/completions",
            json={
                "stream": False,
                "messages": [
                    {"role": "user", "content": "old problem"},
                    {"role": "assistant", "content": "old answer"},
                    {"role": "user", "content": "another question"},
                ],
            },
        )
        self.settle()
        self.assertNotIn("old problem", json.dumps(self.neat.sent[-1][0]))
        self.assertIn("new question", json.dumps(self.neat.sent[-1][0]))

    def test_leaving_vision_retires_capture_even_if_tablet_resends_it(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        self.chat("Describe the scene")
        self.settle()
        self.client.post("/api/mode", json={"mode": "assistant"})
        self.assertIsNone(self.service.sessions.get().frame)
        self.assertNotIn("image_url", json.dumps(self.service.sessions.get().history))
        self.client.post(
            "/v1/chat/completions",
            json={
                "stream": False,
                "messages": [
                    {
                        "role": "user",
                        "content": [
                            {"type": "text", "text": "old scene"},
                            {
                                "type": "image_url",
                                "image_url": {"url": "data:image/jpeg;base64,anBlZw=="},
                            },
                        ],
                    },
                    {"role": "assistant", "content": "old scene reply"},
                    {"role": "user", "content": "Navigate to San Francisco"},
                ],
            },
        )
        self.settle()
        self.assertNotIn("image_url", json.dumps(self.neat.sent[-1][0]))
        self.client.post("/api/mode", json={"mode": "vision"})
        self.assertIsNone(self.service.sessions.get().frame)

    def test_snapshot_endpoint_expires_idle_capture_without_state_poll(self):
        item = self.service.sessions.get()
        item.frame = self.frame
        item.last_activity = time.monotonic() - 601
        self.assertEqual(self.client.get("/api/camera/frame").status_code, 404)

    def test_polling_does_not_extend_context_lifetime(self):
        session = self.service.sessions.get()
        session.last_activity = time.monotonic() - 500
        before = session.last_activity
        self.client.get("/api/state")
        self.assertEqual(session.last_activity, before)
        turn = self.service._reserve(session)
        session.last_activity = time.monotonic() - 700
        session.history = [{"role": "user", "content": "keep while active"}]
        self.client.get("/api/state")
        self.assertTrue(session.history)
        self.service._release(turn)
        self.assertLess(time.monotonic() - session.last_activity, 1)

    def test_homework_followup_keeps_problem_answer_and_selected_image(self):
        self.client.post("/api/mode", json={"mode": "learning"})
        self.service.sessions.get().frame = self.frame
        first = self.chat("Help me solve the equation in this picture")
        self.settle()
        self.assertEqual(first.status_code, 200)
        response = self.chat("Explain that step more simply")
        self.settle()
        self.assertEqual(response.status_code, 200)
        self.camera.snapshot.assert_not_called()
        sent = self.neat.sent[-1][0]
        self.assertEqual([m["role"] for m in sent], ["system", "user", "assistant", "user"])
        self.assertEqual(
            sent[1]["content"][0]["text"], "Help me solve the equation in this picture"
        )
        self.assertIn("END * café", sent[2]["content"])
        self.assertEqual(
            sum(
                p.get("type") == "image_url"
                for m in sent
                if isinstance(m["content"], list)
                for p in m["content"]
            ),
            1,
        )
        self.assertEqual(sent[-1]["content"][-1]["type"], "image_url")
        self.assertEqual(sent[-1]["content"][0]["text"], "Explain that step more simply")
        self.assertEqual(self.neat.adapters[-1], "math")

    def test_visual_followup_keeps_image_and_conversation(self):
        self.chat("What can you see?")
        self.settle()
        self.camera.snapshot.reset_mock()
        self.camera.snapshot.side_effect = ServiceError("camera now offline", 503)
        response = self.chat("What color is it?")
        self.settle()
        self.assertEqual(response.status_code, 200)
        self.camera.snapshot.assert_not_called()
        sent = self.neat.sent[-1][0]
        self.assertEqual([m["role"] for m in sent], ["system", "user", "assistant", "user"])
        self.assertEqual(
            sum(
                p.get("type") == "image_url"
                for m in sent
                if isinstance(m["content"], list)
                for p in m["content"]
            ),
            1,
        )
        self.assertEqual(sent[-1]["content"][-1]["type"], "image_url")
        self.assertEqual(sent[-1]["content"][0]["text"], "What color is it?")

    def test_explicit_visual_request_replaces_previous_image(self):
        self.chat("What can you see?")
        self.settle()
        fresh = Frame("fresh", time.time(), time.monotonic(), b"new jpeg")
        self.camera.snapshot.return_value = fresh
        self.chat("Look again")
        self.settle()
        self.assertEqual(self.camera.snapshot.call_count, 2)
        self.assertEqual(self.service.sessions.get().frame.id, "fresh")
        content = self.neat.sent[-1][0][-1]["content"]
        self.assertTrue(content[-1]["image_url"]["url"].endswith("bmV3IGpwZWc="))

    def test_capture_failure_never_reports_success_or_changes_mode(self):
        self.camera.snapshot.side_effect = ServiceError("Camera offline", 503)
        response = self.chat("Take a picture")
        self.assertEqual(response.status_code, 503)
        self.settle()
        self.assertEqual(self.client.get("/api/state").json["mode"], "assistant")
        self.assertEqual(self.neat.sent, [])

    def test_visual_stream_wraps_plain_text_for_neatride_speech(self):
        def describe(*args):
            yield "text", "A table "
            yield "text", "and a chair."
            yield "finish", "stop"

        self.neat.events = describe
        response = self.chat("Describe the scene", stream=True)
        chunks = [
            json.loads(line[6:])
            for line in response.text.splitlines()
            if line.startswith("data: ") and line != "data: [DONE]"
        ]
        content = "".join(c["choices"][0]["delta"].get("content", "") for c in chunks)
        self.assertEqual(json.loads(content), {"reply": "A table and a chair."})
        self.assertIsNone(chunks[-1]["choices"][0]["delta"].get("content"))
        self.settle()

    def test_stop_camera_mode_does_not_require_camera(self):
        self.client.post("/api/mode", json={"mode": "vision"})
        self.camera.snapshot.side_effect = ServiceError("camera offline", 503)
        self.assertEqual(self.chat("Stop camera game").status_code, 200)
        self.assertEqual(self.client.get("/api/state").json["mode"], "assistant")

    def test_legacy_input_marker_and_user_attachment(self):
        self.chat("Conversation History:\nCurrent Input: old\nCurrent Input: new")
        self.assertEqual(self.neat.sent[-1][0][-1]["content"][0]["text"], "new")


class ClientContractTests(unittest.TestCase):
    def setUp(self):
        self.client = NeatClient(Config())
        self.response = Mock(ok=True, headers={})
        self.response.__enter__ = Mock(return_value=self.response)
        self.response.__exit__ = Mock(return_value=False)

    def test_adapter_payload_and_strict_ack(self):
        self.response.json.return_value = {"status": "ok", "model": "neatride", "lora": "math"}
        with patch(
            "neatride_service.neat_client.requests.request", return_value=self.response
        ) as request:
            self.client.set_adapter("math")
            self.assertEqual(
                request.call_args.kwargs["json"], {"model": "neatride", "name": "math"}
            )
            self.response.json.return_value = {"status": "ok"}
            with self.assertRaises(ServiceError):
                self.client.set_adapter("math")

    def test_malformed_backend_json_is_a_gateway_error(self):
        self.response.json.return_value = []
        with patch("neatride_service.neat_client.requests.request", return_value=self.response):
            with self.assertRaises(ServiceError) as error:
                self.client.set_adapter("math")
            self.assertEqual(error.exception.status, 502)

    def test_asr_uses_multipart_neat_endpoint(self):
        self.response.json.return_value = {"text": "hello"}
        with patch(
            "neatride_service.neat_client.requests.request", return_value=self.response
        ) as request:
            self.client.transcribe(b"wav", "q.wav", "en")
            self.assertTrue(request.call_args.args[1].endswith("/v1/audio/transcriptions"))
            self.assertEqual(request.call_args.kwargs["data"]["model"], "whisper")
            self.assertEqual(request.call_args.kwargs["files"]["file"][1], b"wav")

    def test_sse_and_truncated_stream(self):
        self.response.headers = {"Content-Type": "text/event-stream"}
        self.response.iter_lines.return_value = iter(
            [
                'data: {"choices":[{"delta":{"content":"END"}}]}',
                "",
                'data: {"choices":[{"finish_reason":"length"}]}',
                "",
                "data: [DONE]",
                "",
            ]
        )
        with patch("neatride_service.neat_client.requests.request", return_value=self.response):
            events = list(self.client.events([], {}, threading.Event()))
            self.assertEqual(
                [e for e in events if e[0] != "metrics"], [("text", "END"), ("finish", "length")]
            )
            self.assertGreater(events[0][1]["backend_request_bytes"], 0)
            self.assertIn("request_encode_ms", events[0][1])
            self.assertIn("backend_headers_ms", events[1][1])
            self.response.iter_lines.return_value = iter(['data: {"choices":[]}', ""])
            with self.assertRaises(ServiceError):
                list(self.client.events([], {}, threading.Event()))


class CameraTests(unittest.TestCase):
    def test_real_tcp_partial_reads_eof_and_close(self):
        server = socket.socket()
        server.bind(("127.0.0.1", 0))
        server.listen()
        self.addCleanup(server.close)
        release = threading.Event()

        def send():
            with server.accept()[0] as conn:
                conn.sendall(b"abc")
                time.sleep(0.03)
                conn.sendall(b"def")
                release.wait(2)

        thread = threading.Thread(target=send, daemon=True)
        thread.start()
        camera = Camera(
            Config(
                camera_port=server.getsockname()[1],
                camera_width=2,
                camera_height=2,
                camera_timeout=0.5,
            ),
            encoder=lambda raw, *_: raw,
        )
        self.addCleanup(camera.close)
        frame = camera.snapshot()
        self.assertEqual(frame.jpeg, b"abcdef")
        self.assertEqual(frame.metadata()["timestamp_kind"], "receiver_time")
        camera.close()
        release.set()
        thread.join(1)
        self.assertFalse(camera.status()["running"])

    def test_missing_camera_has_bounded_failure(self):
        server = socket.socket()
        server.bind(("127.0.0.1", 0))
        port = server.getsockname()[1]
        server.close()
        camera = Camera(Config(camera_port=port, camera_timeout=0.1))
        try:
            with self.assertRaises(ServiceError):
                camera.snapshot()
        finally:
            camera.close()
        self.assertFalse(camera.status()["running"])


class DeviceCameraCodecTests(unittest.TestCase):
    def test_nv12_to_jpeg_when_codec_installed(self):
        try:
            import cv2
            import numpy as np
        except ImportError:
            self.skipTest("OpenCV/numpy not installed in this host test environment")
        from neatride_service.camera import encode_nv12

        jpeg = encode_nv12(bytes([100] * 4 + [128, 128]), 2, 2)
        image = cv2.imdecode(np.frombuffer(jpeg, dtype=np.uint8), cv2.IMREAD_COLOR)
        self.assertEqual(image.shape, (2, 2, 3))


if __name__ == "__main__":
    unittest.main()
