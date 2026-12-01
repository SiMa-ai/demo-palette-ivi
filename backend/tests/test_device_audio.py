import unittest
from unittest.mock import Mock, patch
from neatride_service.device_audio import DeviceAudio, wake_command
from neatride_service.errors import ServiceError


class DeviceAudioTest(unittest.TestCase):
    def bridge(self):
        with patch("threading.Thread.start"):
            bridge = DeviceAudio(Mock(), "plughw:CARD=AIMICM6,DEV=0")
            bridge.sounds = False
            return bridge

    def test_question_timeout_is_per_capture_and_resets(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b.listen("tablet", no_speech_ms=6000)
        self.assertEqual(b.active_no_speech_ms, 6000)
        b.listen("tablet")
        self.assertEqual(b.active_no_speech_ms, 3000)
        with self.assertRaises(ServiceError):
            b.listen("tablet", no_speech_ms=0)

    def test_phrase_requires_prefix(self):
        self.assertEqual(wake_command("Hey Seema, look around"), "look around")
        self.assertEqual(wake_command("Hey SiMa"), "")
        self.assertIsNone(wake_command("someone said hey sima yesterday"))

    def test_lease_and_single_owner(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        self.assertTrue(b._eligible())
        with self.assertRaises(ServiceError):
            b.heartbeat("other", True, True)
        b.expires = 0
        self.assertFalse(b._eligible())
        b.heartbeat("other", True, True)
        self.assertEqual(b.owner, "other")

    def test_event_delivered_until_ack(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b._event("command", text="look around")
        self.assertFalse(b._eligible())
        event = b.heartbeat("tablet", True, True)["event"]
        self.assertEqual(b.heartbeat("tablet", True, True)["event"], event)
        self.assertIsNone(b.heartbeat("tablet", True, True, event["id"])["event"])
        self.assertTrue(b._eligible())

    def test_busy_and_stop_interrupt_capture(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        proc = Mock()
        proc.poll.return_value = None
        b.proc = proc
        b.heartbeat("tablet", True, False)
        proc.terminate.assert_called_once()
        self.assertFalse(b._eligible())
        b.listen("tablet")
        self.assertTrue(b._eligible())
        b.stop("tablet")
        self.assertFalse(b._eligible())
        self.assertFalse(b.forced)

    @staticmethod
    def wav():
        import io
        import wave

        output = io.BytesIO()
        with wave.open(output, "wb") as wav:
            wav.setnchannels(1)
            wav.setsampwidth(2)
            wav.setframerate(16000)
            wav.writeframes(b"\0" * 320)
        return output.getvalue()

    def test_playback_pauses_input_and_stays_on_device(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        proc = Mock()
        proc.returncode = 0
        proc.poll.return_value = 0

        def playing(*args, **kwargs):
            self.assertFalse(b._eligible())

        proc.communicate.side_effect = playing
        with patch("subprocess.Popen", return_value=proc) as popen:
            b.playback("tablet", self.wav())
            self.assertIn("plughw:CARD=AIMICM6,DEV=0", popen.call_args.args[0])
        self.assertFalse(b.playing)

    def test_prepared_audio_is_bounded_and_consumed_once(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        tickets = [b.store_audio("tablet", self.wav(), 50) for _ in range(3)]
        with self.assertRaises(ServiceError):
            b.store_audio("tablet", self.wav(), 50)
        with patch.object(b, "playback") as playback:
            self.assertEqual(b.play_prepared("tablet", tickets[0]["token"])["synthesis_ms"], 50)
            playback.assert_called_once()
            with self.assertRaises(ServiceError):
                b.play_prepared("tablet", tickets[0]["token"])
        b.stop("tablet")
        self.assertEqual(b.prepared, {})

    def test_busy_heartbeats_do_not_repeatedly_reset_audio(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b.heartbeat("tablet", True, False)
        epoch = b.epoch
        b.heartbeat("tablet", True, False)
        self.assertEqual(b.epoch, epoch)

    def test_stop_terminates_playback(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b.play_proc = Mock()
        b.play_proc.poll.return_value = None
        b.stop("tablet")
        b.play_proc.terminate.assert_called_once()

    def test_partial_pipe_reads_preserve_audio(self):
        import io
        import struct
        import wave

        b = self.bridge()
        b.heartbeat("tablet", True, True, sounds=False)
        raw = io.BytesIO(
            struct.pack("<h", 0) * 1600
            + struct.pack("<h", 400) * 6400
            + struct.pack("<h", 0) * 11200
        )
        proc = Mock()
        proc.poll.return_value = None
        proc.stdout.read.side_effect = lambda n: raw.read(min(n, 137))
        with (
            patch("subprocess.Popen", return_value=proc),
            patch("select.select", return_value=([proc.stdout], [], [])),
        ):
            audio = b._capture(b.epoch, False)
        with wave.open(io.BytesIO(audio)) as wav:
            self.assertEqual(wav.getframerate(), 16000)
            self.assertGreater(wav.getnframes(), 6400)
        self.assertEqual(b.capture_metrics["endpoint"], "silence")

    def test_listening_and_submission_cues_are_distinct_and_cancellable(self):
        from types import SimpleNamespace

        b = self.bridge()
        b.heartbeat("tablet", True, True, sounds=True)
        with (
            patch(
                "threading.Thread", side_effect=lambda target, **kw: SimpleNamespace(start=target)
            ),
            patch("subprocess.run") as run,
        ):
            b.cue(True, b.epoch)
            first = run.call_args.kwargs["input"]
            b.cue(False, b.epoch)
            second = run.call_args.kwargs["input"]
            self.assertNotEqual(first, second)
            count = run.call_count
            b.cue(True, b.epoch - 1)
            self.assertEqual(run.call_count, count)
            b.sounds = False
            b.cue(True, b.epoch)
            self.assertEqual(run.call_count, count)

    def test_followup_restarts_existing_wake_capture(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        epoch = b.epoch
        proc = Mock()
        proc.poll.return_value = None
        b.proc = proc
        b.listen("tablet")
        self.assertGreater(b.epoch, epoch)
        self.assertTrue(b.forced)
        self.assertTrue(b._eligible())
        proc.terminate.assert_called_once()

    def test_fresh_listen_discards_undelivered_previous_command(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b._event("command", text="old command")
        b.listen("tablet")
        self.assertIsNone(b.pending)
        self.assertTrue(b.forced)

    def test_shorter_gate_cuts_a_mid_phrase_pause(self):
        # Quantify the tradeoff: 300 ms of hesitation must survive a 400 ms gate,
        # but cannot survive a 300 ms gate without a semantic turn detector.
        import io
        import struct
        import wave

        lengths = []
        for gate in (300, 400):
            b = self.bridge()
            b.silence_ms = gate
            b.heartbeat("tablet", True, True, sounds=False)
            raw = io.BytesIO(
                struct.pack("<h", 400) * 6400
                + struct.pack("<h", 0) * 4800
                + struct.pack("<h", 400) * 6400
                + struct.pack("<h", 0) * 8000
            )
            proc = Mock()
            proc.poll.return_value = None
            proc.stdout.read.side_effect = raw.read
            with (
                patch("subprocess.Popen", return_value=proc) as spawn,
                patch("select.select", return_value=([proc.stdout], [], [])),
            ):
                audio = b._capture(b.epoch, False)
            self.assertIn("--period-time=20000", spawn.call_args.args[0])
            with wave.open(io.BytesIO(audio)) as wav:
                lengths.append(wav.getnframes())
        self.assertLess(lengths[0], 16000)
        self.assertGreater(lengths[1], 16000)

    def test_playback_gain_preserves_sample_values(self):
        import io
        import wave
        import array

        b = self.bridge()
        b.heartbeat("tablet", True, True, volume=0.65)
        source = array.array("h", [-32768, -12000, -1, 0, 1, 12000, 32767])
        output = io.BytesIO()
        with wave.open(output, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(16000)
            w.writeframes(source.tobytes())
        proc = Mock()
        proc.returncode = 0
        proc.poll.return_value = 0
        with patch("subprocess.Popen", return_value=proc):
            report = b.playback("tablet", output.getvalue())
        with wave.open(io.BytesIO(proc.communicate.call_args.args[0])) as w:
            actual = array.array("h", w.readframes(w.getnframes()))
        self.assertEqual(list(actual), [int(x * 0.65) for x in source])
        self.assertGreaterEqual(report["playback_total_ms"], report["player_launch_ms"])

    def test_followup_cue_occurs_on_first_pcm_not_speech(self):
        import io
        import struct

        b = self.bridge()
        b.heartbeat("tablet", True, True, sounds=False)
        raw = io.BytesIO(
            struct.pack("<h", 0) * 3200
            + struct.pack("<h", 400) * 6400
            + struct.pack("<h", 0) * 8000
        )
        proc = Mock()
        proc.poll.return_value = None
        proc.stdout.read.side_effect = raw.read
        with (
            patch("subprocess.Popen", return_value=proc),
            patch("select.select", return_value=([proc.stdout], [], [])),
            patch.object(b, "cue") as cue,
        ):
            cue.side_effect = lambda *_: self.assertEqual(raw.tell(), 640)
            b._capture(b.epoch, True)
            cue.assert_called_once_with(True, b.epoch)

    def test_unconfirmed_wake_capture_does_not_play_ready_tone(self):
        import io
        import struct

        b = self.bridge()
        b.heartbeat("tablet", True, True)
        raw = io.BytesIO(struct.pack("<h", 400) * 6400 + struct.pack("<h", 0) * 16000)
        proc = Mock()
        proc.poll.return_value = None
        proc.stdout.read.side_effect = raw.read
        with (
            patch("subprocess.Popen", return_value=proc),
            patch("select.select", return_value=([proc.stdout], [], [])),
            patch.object(b, "cue") as cue,
        ):
            self.assertTrue(b._capture(b.epoch, False))
            cue.assert_not_called()

    def test_active_listen_expires_after_three_seconds_without_speech(self):
        import io
        import struct

        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b.sounds = False  # This timeout test must not launch real audio cue threads.
        raw = io.BytesIO(struct.pack("<h", 0) * 16000 * 8)
        proc = Mock()
        proc.poll.return_value = None
        proc.stdout.read.side_effect = raw.read
        with (
            patch("subprocess.Popen", return_value=proc),
            patch("select.select", return_value=([proc.stdout], [], [])),
        ):
            self.assertEqual(b._capture(b.epoch, True), b"")
        self.assertEqual(raw.tell(), 16000 * 2 * 3)

    def test_music_stays_ducked_while_waiting_for_followup_speech(self):
        b = self.bridge()
        b.music = Mock()
        b.heartbeat("tablet", True, True)
        b.listen("tablet")
        b.music.suppress.assert_called_with(True)
        b.phase = "armed"
        b.heartbeat("tablet", True, True)
        b.music.suppress.assert_called_with(True)

    def test_cancelled_capture_does_not_enter_error_backoff(self):
        class Done(BaseException):
            pass

        b = self.bridge()
        b.heartbeat("tablet", True, True)
        sleeps = []

        def sleep(seconds):
            sleeps.append(seconds)
            if len(sleeps) == 2:
                raise Done()

        def cancelled(*args):
            b.epoch += 1
            raise RuntimeError("capture pipe closed by stop")

        with (
            patch("time.sleep", side_effect=sleep),
            patch.object(b, "_capture", side_effect=cancelled),
        ):
            with self.assertRaises(Done):
                b._run()
        self.assertEqual(sleeps, [0.05, 0.05])
        self.assertEqual(b.error, "")

    def test_wake_recognition_does_not_signal_capture_ready(self):
        class Done(BaseException):
            pass

        for text in ("Hey SiMa", "Hey SiMa, open the windows"):
            b = self.bridge()
            b.heartbeat("tablet", True, True)
            b.service.client.transcribe.return_value = {"text": text}
            sleeps = []

            def sleep(seconds):
                sleeps.append(seconds)
                if len(sleeps) == 2:
                    raise Done()

            with (
                patch("time.sleep", side_effect=sleep),
                patch.object(b, "_capture", return_value=self.wav()),
                patch.object(b, "cue") as cue,
            ):
                with self.assertRaises(Done):
                    b._run()
                cue.assert_not_called()
            self.assertEqual(b.pending["type"], "command")

    def test_explicit_listen_preserves_quiet_initial_words_after_ready(self):
        import io
        import struct
        import wave

        # A 900ms quiet prefix precedes strong speech; it must not be cropped.
        prefix = struct.pack("<h", 20) * 14400
        strong = struct.pack("<h", 400) * 6400
        silence = struct.pack("<h", 0) * 8000
        b = self.bridge()
        b.silence_ms = 500
        b.heartbeat("tablet", True, True, sounds=False)
        raw = io.BytesIO(prefix + strong + silence)
        proc = Mock()
        proc.poll.return_value = None
        proc.stdout.read.side_effect = raw.read
        with (
            patch("subprocess.Popen", return_value=proc),
            patch("select.select", return_value=([proc.stdout], [], [])),
        ):
            audio = b._capture(b.epoch, True)
        with wave.open(io.BytesIO(audio)) as wav:
            actual = wav.readframes(wav.getnframes())
        self.assertEqual(actual, prefix + strong + silence)
        self.assertTrue(b.capture_metrics["retained_from_ready"])
        self.assertEqual(b.capture_metrics["silence_gate_ms"], 500)

    def test_diagnostic_requires_arming_and_stops_after_two(self):
        import tempfile
        import json
        from pathlib import Path

        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            b = self.bridge()
            audio = self.wav()
            with patch.dict("os.environ", {"NEATRIDE_AUDIO_DIAGNOSTICS": str(root)}):
                b._save_armed_diagnostic(audio, "not armed")
                self.assertEqual(list(root.iterdir()), [])
                (root / "remaining").write_text("2")
                for capture in (10, 11, 12):
                    b.capture_id = capture
                    b._save_armed_diagnostic(audio, "full phrase")
            self.assertEqual(len(list(root.glob("*.wav"))), 2)
            self.assertEqual((root / "capture-10.wav").read_bytes(), audio)
            self.assertEqual(
                json.loads((root / "capture-11.json").read_text())["transcript"], "full phrase"
            )
            self.assertEqual((root / "remaining").read_text(), "0")

    def test_ready_tone_experiment_does_not_disable_end_tone(self):
        from types import SimpleNamespace

        b = self.bridge()
        b.heartbeat("tablet", True, True, sounds=True)
        with (
            patch.dict("os.environ", {"NEATRIDE_READY_TONE": "false"}),
            patch(
                "threading.Thread", side_effect=lambda target, **kw: SimpleNamespace(start=target)
            ),
            patch("subprocess.run") as run,
        ):
            b.cue(True, b.epoch)
            run.assert_not_called()
            b.cue(False, b.epoch)
            run.assert_called_once()

    def test_continuous_capture_reuses_reader_and_retains_turn_prefix(self):
        import struct
        import io
        import wave

        b = self.bridge()
        b.heartbeat("tablet", True, True, sounds=False)
        b.silence_ms = 500
        b.continuous = Mock()
        b.continuous.pid = 123
        frames = (
            [struct.pack("<h", 20) * 320] * 45
            + [struct.pack("<h", 400) * 320] * 20
            + [b"\0" * 640] * 25
        )
        for _ in range(2):
            b.continuous.read.side_effect = list(frames)
            with patch("subprocess.Popen") as spawn:
                audio = b._capture(b.epoch, True)
                spawn.assert_not_called()
            with wave.open(io.BytesIO(audio)) as wav:
                self.assertEqual(wav.readframes(wav.getnframes()), b"".join(frames))
            self.assertEqual(b.capture_metrics["capture_pid"], 123)
            b._interrupt()
        self.assertEqual(b.continuous.fresh.call_count, 2)

    def test_continuous_queue_is_bounded_and_fresh_clears_old_audio(self):
        from neatride_service.continuous_pcm import ContinuousPCM

        with patch("threading.Thread.start"):
            pcm = ContinuousPCM("test", lambda: True)
        for i in range(10):
            pcm.frames.append(bytes([i]))
        self.assertEqual(len(pcm.frames), 4)
        pcm.fresh()
        self.assertIsNone(pcm.read(timeout=0))
        pcm.frames.append(b"new")
        self.assertEqual(pcm.read(timeout=0), b"new")

    def test_barge_interrupts_playback_blocks_stale_speech_and_preserves_capture(self):
        b = self.bridge()
        b.wake = Mock()
        b.continuous = Mock()
        b.heartbeat("tablet", True, False, barge_in=True)
        b.playing = True
        b.play_proc = Mock()
        b.play_proc.poll.return_value = None
        revision = b.speech_revision
        b.prepared["old"] = "old"
        b._barge_detected()
        b.play_proc.terminate.assert_called_once()
        b.continuous.hold_handoff.assert_called_once()
        self.assertEqual(b.pending["type"], "barge_in")
        self.assertFalse(b.prepared)
        with self.assertRaises(ServiceError):
            b.store_audio("tablet", b"audio", 1)
        with self.assertRaises(ServiceError):
            b.playback("tablet", self.wav())
        b._barge_detected()
        b.play_proc.terminate.assert_called_once()
        b.playing = False
        b.listen("tablet")
        with self.assertRaises(ServiceError):
            b.store_audio("tablet", b"late", 1, revision)
        self.assertTrue(b._eligible())

    def test_barge_is_opt_in_and_requires_playback_and_live_lease(self):
        b = self.bridge()
        b.wake = Mock()
        b.continuous = Mock()
        b.heartbeat("tablet", True, False)
        b.playing = True
        b._barge_detected()
        self.assertIsNone(b.pending)
        b.heartbeat("tablet", True, False, barge_in=True)
        b.expires = 0
        b._barge_detected()
        self.assertIsNone(b.pending)

    def test_handoff_audio_survives_fresh_once_then_returns_to_bounded_queue(self):
        from neatride_service.continuous_pcm import ContinuousPCM

        with patch("threading.Thread.start"):
            pcm = ContinuousPCM("test", lambda: True)
        pcm.history.extend([b"wake", b"first word"])
        pcm.hold_handoff()
        pcm.handoff.append(b"next word")
        pcm.fresh()
        self.assertEqual([pcm.read(0) for _ in range(3)], [b"wake", b"first word", b"next word"])
        self.assertEqual(pcm.frames.maxlen, 4)
        pcm.fresh()
        self.assertIsNone(pcm.read(0))

    def test_speech_barge_can_interrupt_thinking_but_not_idle(self):
        b = self.bridge()
        b.wake = Mock()
        b.continuous = Mock()
        b.heartbeat("tablet", True, True, barge_in=True, responding=False)
        self.assertFalse(b._barge_eligible())
        b.heartbeat("tablet", True, False, barge_in=True, responding=True)
        self.assertTrue(b._barge_eligible())
        b._barge_detected()
        b.continuous.hold_handoff.assert_called_once_with(preroll_frames=75)
        self.assertEqual(b.pending["type"], "barge_in")

    def test_dedicated_wake_is_idle_only_and_does_not_require_asr(self):
        import time

        b = self.bridge()
        b.keyword = Mock()
        b.continuous = Mock()
        b.heartbeat("tablet", True, True)
        self.assertTrue(b._keyword_eligible())
        b._keyword_detected(time.monotonic() - 0.1)
        self.assertEqual(b.pending["type"], "command")
        self.assertEqual(b.pending["text"], "")
        self.assertEqual(b.pending["stt_ms"], 0)
        b.service.client.transcribe.assert_not_called()
        self.assertFalse(b._keyword_eligible())
        b.listen("tablet")
        self.assertFalse(b._keyword_eligible())

    def test_zero_preroll_does_not_reintroduce_wake_audio(self):
        from neatride_service.continuous_pcm import ContinuousPCM

        with patch("threading.Thread.start"):
            p = ContinuousPCM("test", lambda: True)
        p.history.append(b"wake")
        p.hold_handoff(0)
        p.handoff.append(b"command")
        p.fresh()
        self.assertEqual(p.read(0), b"command")
        self.assertIsNone(p.read(0))

    def test_interrupted_synthesis_has_machine_readable_cancellation(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        revision = b.speech_revision
        b.stop("tablet")
        with self.assertRaises(ServiceError) as error:
            b.store_audio("tablet", b"audio", 1, revision)
        self.assertEqual(error.exception.code, "audio_interrupted")

    def test_playback_waits_for_previous_player_instead_of_busy_error(self):
        import threading
        import time

        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b.playing = True

        def finish():
            time.sleep(0.03)
            with b.playback_done:
                b.playing = False
                b.playback_done.notify_all()

        threading.Thread(target=finish).start()
        proc = Mock()
        proc.returncode = 0
        proc.poll.return_value = 0
        with patch("subprocess.Popen", return_value=proc):
            b.playback("tablet", self.wav())
        proc.communicate.assert_called_once()
        self.assertFalse(b.playing)

    def test_queued_playback_is_cancelled_without_starting_player(self):
        import threading
        import time

        b = self.bridge()
        b.heartbeat("tablet", True, True)
        b.playing = True

        def stop():
            time.sleep(0.03)
            b.stop("tablet")

        threading.Thread(target=stop).start()
        with patch("subprocess.Popen") as player:
            with self.assertRaises(ServiceError) as error:
                b.playback("tablet", self.wav())
        self.assertEqual(error.exception.code, "audio_interrupted")
        player.assert_not_called()

    def test_player_exit_after_stop_is_cancellation_not_device_failure(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        proc = Mock()
        proc.returncode = -15
        proc.poll.return_value = -15
        proc.communicate.side_effect = lambda *a, **k: b.stop("tablet")
        with patch("subprocess.Popen", return_value=proc):
            with self.assertRaises(ServiceError) as error:
                b.playback("tablet", self.wav())
        self.assertEqual(error.exception.code, "audio_interrupted")
        self.assertFalse(b.playing)

    def test_unexpected_player_exit_remains_real_failure(self):
        b = self.bridge()
        b.heartbeat("tablet", True, True)
        proc = Mock()
        proc.returncode = 1
        proc.poll.return_value = 1
        with patch("subprocess.Popen", return_value=proc):
            with self.assertRaises(ServiceError) as error:
                b.playback("tablet", self.wav())
        self.assertEqual(error.exception.status, 503)
        self.assertIsNone(error.exception.code)
