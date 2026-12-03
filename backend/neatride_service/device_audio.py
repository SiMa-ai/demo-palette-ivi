"""Opt-in ALSA microphone bridge. One leased tablet owns capture; optional CPU speech interruption."""

import array
import io
import math
import logging
import re
import select
import subprocess
import threading
import time
import wave
import uuid
import os
from .errors import ServiceError

WAKE = re.compile(r"^\s*hey[ ,.!:;\-]+(?:si[ .\-]*ma|seema|sema|zima)\b[ ,.!:;\-]*", re.I)


def wake_command(text):
    match = WAKE.match(text)
    return text[match.end() :].strip() if match else None


class DeviceAudio:
    def __init__(self, service, device):
        self.service, self.device = service, device
        self.output_device = os.getenv("NEATRIDE_DEVICE_OUTPUT", device)
        self.music = None
        if os.getenv("NEATRIDE_DEVICE_MUSIC"):
            from .device_music import DeviceMusic

            self.music = DeviceMusic(os.environ["NEATRIDE_DEVICE_MUSIC"], self.output_device)
        self.capture_ready = threading.Event()
        self.silence_ms = max(200, min(1000, int(os.getenv("NEATRIDE_DEVICE_SILENCE_MS", "500"))))
        self.no_speech_ms = max(
            1000, min(10000, int(os.getenv("NEATRIDE_DEVICE_NO_SPEECH_MS", "3000")))
        )
        self.lock = threading.RLock()
        self.owner = None
        self.expires = 0
        self.enabled = self.available = self.forced = False
        self.phase = "off"
        self.error = ""
        self.pending = None
        self.capture_metrics = {}
        self.capture_id = 0
        self.event_time = 0.0
        self.sequence = 0
        self.epoch = 0
        self.proc = None
        self.playing = False
        self.output_lock = threading.Lock()
        self.playback_done = threading.Condition(self.lock)
        self.play_proc = None
        self.prepared = {}
        self.speech_revision = 0
        self.sounds = True
        self.volume = 0.65
        self.responding = False
        self.continuous = None
        if os.getenv("NEATRIDE_DEVICE_CONTINUOUS_CAPTURE") == "1":
            from .continuous_pcm import ContinuousPCM

            self.continuous = ContinuousPCM(
                self.device,
                lambda: bool(
                    self.owner
                    and time.monotonic() < self.expires
                    and (self.enabled or self.forced or self.responding)
                ),
            )
        self.barge_in = False
        self.barge_pending = False
        self.wake = None
        self.keyword = None
        wake_dir = os.getenv("NEATRIDE_DEVICE_WAKE_DIR")
        if self.continuous and wake_dir:
            try:
                from .device_wake import DeviceWake

                self.wake = DeviceWake(wake_dir, self._barge_eligible, self._barge_detected)
                self.continuous.observer = self._observe_pcm
            except Exception:
                logging.exception("M6 barge-in unavailable; retaining standard audio")
        if self.continuous and wake_dir and os.getenv("NEATRIDE_DEVICE_IDLE_KEYWORD", "0") == "1":
            try:
                from .device_keyword import DeviceKeyword

                self.keyword = DeviceKeyword(
                    wake_dir, self._keyword_eligible, self._keyword_detected
                )
                self.continuous.observer = self._observe_pcm
            except Exception:
                logging.exception("M6 dedicated wake unavailable; retaining Whisper activation")
        self.thread = threading.Thread(target=self._run, daemon=True, name="m6-capture")
        self.thread.start()

    def heartbeat(
        self,
        owner,
        enabled,
        available,
        ack=0,
        sounds=True,
        volume=0.65,
        barge_in=False,
        responding=False,
    ):
        with self.lock:
            now = time.monotonic()
            if self.owner != owner:
                if now < self.expires:
                    raise ServiceError("M6 is in use by another tablet session", 409)
                self._interrupt()
                self.prepared.clear()
                self.speech_revision += 1
                self.barge_pending = False
                if self.continuous:
                    self.continuous.discard_handoff()
                self.owner = owner
                self.pending = None
                self.forced = False
            was_allowed = self.available and (self.enabled or self.forced)
            self.responding = bool(responding)
            self.barge_in = bool(barge_in) and self.wake is not None
            self.sounds = bool(sounds)
            self.volume = max(0.0, min(1.0, float(volume)))
            self.prepared = {k: v for k, v in self.prepared.items() if now - v[0] < 60}
            self.expires = now + 4
            self.enabled, self.available = bool(enabled), bool(available)
            if self.pending and self.pending["id"] == ack:
                logging.info(
                    "M6 handoff: event=%s ack_ms=%.1f", ack, (now - self.event_time) * 1000
                )
                self.pending = None
            if was_allowed and (not self.available or not (self.enabled or self.forced)):
                self._interrupt()
            if self.music:
                self.music.suppress(
                    not self.available
                    or self.playing
                    or self.forced
                    or self.phase in ("listening", "transcribing", "checking_wake")
                )
            return dict(
                wake_detector="sherpa" if self.keyword else "whisper",
                barge_available=self.wake is not None,
                barge_in=self.barge_in,
                phase=self.phase,
                error=self.error,
                event=self.pending,
                capture_id=self.capture_id,
                device=self.device,
                music=self.music.state() if self.music else None,
            )

    def _observe_pcm(self, pcm):
        if self.wake:
            self.wake.feed(pcm)
        if self.keyword:
            self.keyword.feed(pcm)

    def _keyword_eligible(self):
        return bool(self._eligible() and self.enabled and not self.forced and not self.responding)

    def _keyword_detected(self, end):
        with self.lock:
            if not self._keyword_eligible():
                return
            retained = max(0, min(75, math.ceil((time.monotonic() - end) * 50)))
            self.continuous.hold_handoff(preroll_frames=retained)
            self._interrupt()
            # Existing blank-command handoff immediately opens the conversation.
            # Whisper transcribes only the subsequent request, never gates wake.
            self._event("command", text="", stt_ms=0, wake_detector="sherpa", capture_metrics={})
            logging.info("M6 dedicated wake: Hey SiMa detected; retained_ms=%s", retained * 20)

    def _barge_eligible(self):
        return bool(
            self.barge_in
            and (self.responding or (self.enabled and self.playing))
            and not self.barge_pending
            and self.owner
            and time.monotonic() < self.expires
        )

    def _barge_detected(self):
        with self.lock:
            if not self._barge_eligible():
                return
            self.continuous.hold_handoff(preroll_frames=75)
            self.speech_revision += 1
            self.barge_pending = True
            self.prepared.clear()
            self._interrupt()
            if self.play_proc and self.play_proc.poll() is None:
                self.play_proc.terminate()
            self._event("barge_in")
            logging.info("M6 barge-in: CPU speech detected; playback interrupted; capture retained")

    def listen(self, owner, wait_ready=False, no_speech_ms=None):
        if no_speech_ms is not None and (
            type(no_speech_ms) is not int or not 1000 <= no_speech_ms <= 10000
        ):
            raise ServiceError("Invalid no-speech timeout", 400)
        requested = time.monotonic()
        with self.lock:
            if owner != self.owner or time.monotonic() >= self.expires:
                raise ServiceError("Connect the tablet to M6 audio first", 409)
            # Restart an already-armed wake capture with follow-up semantics.
            # Otherwise its old forced=False snapshot discards a wake-free reply.
            self._interrupt()
            self.pending = None
            self.barge_pending = False
            self.active_no_speech_ms = no_speech_ms or self.no_speech_ms
            self.forced = True
            self.available = True
            if self.music:
                self.music.suppress(True)
            self.error = ""
        if wait_ready and not self.capture_ready.wait(2):
            raise ServiceError("M6 microphone is not ready yet", 503)
        if wait_ready:
            logging.info(
                "M6 ready: capture=%s ready_ms=%.1f",
                self.capture_id,
                (time.monotonic() - requested) * 1000,
            )

    def stop(self, owner):
        with self.lock:
            if self.owner == owner:
                self.speech_revision += 1
                self.barge_pending = False
                if self.continuous:
                    self.continuous.discard_handoff()
                self.forced = False
                self.available = False
                self.pending = None
                self.prepared.clear()
                if self.play_proc and self.play_proc.poll() is None:
                    self.play_proc.terminate()
                self._interrupt()

    def _interrupt(self):
        self.capture_ready.clear()
        self.epoch += 1
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
        self.phase = "paused" if self.playing else "off"

    def _eligible(self):
        return (
            self.owner
            and time.monotonic() < self.expires
            and self.available
            and (self.enabled or self.forced)
            and not self.pending
            and not self.playing
        )

    def _capture(self, epoch, forced):
        proc = None
        if self.continuous:
            self.continuous.fresh()
        else:
            proc = subprocess.Popen(
                [
                    "arecord",
                    "-q",
                    "-D",
                    self.device,
                    "-t",
                    "raw",
                    "-f",
                    "S16_LE",
                    "-r",
                    "16000",
                    "-c",
                    "1",
                    "--buffer-time=80000",
                    "--period-time=20000",
                ],
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                bufsize=0,
            )
            with self.lock:
                if epoch != self.epoch:
                    proc.terminate()
                self.proc = proc
        partial = bytearray()
        chunks = []
        preroll = []
        voiced = quiet = elapsed = 0
        started = False
        noise = 8.0
        began = time.monotonic()
        speech_started = None
        last_active = None
        try:
            while time.monotonic() - began < 12:
                with self.lock:
                    if epoch != self.epoch or not self._eligible():
                        return None
                if self.continuous:
                    pcm = self.continuous.read()
                    if pcm is None:
                        continue
                else:
                    if not select.select([proc.stdout], [], [], 0.1)[0]:
                        continue
                    chunk = proc.stdout.read(640 - len(partial))
                    if not chunk:
                        raise RuntimeError(
                            "M6 capture stopped; check USB connection or audio-device ownership"
                        )
                    partial.extend(chunk)
                    if len(partial) < 640:
                        continue
                    pcm = bytes(partial)
                    partial.clear()
                with self.lock:
                    if epoch != self.epoch:
                        return None
                    first_pcm = not self.capture_ready.is_set()
                    self.capture_ready.set()
                if first_pcm and forced:
                    self.cue(True, epoch)
                values = array.array("h", pcm)
                rms = math.sqrt(sum(v * v for v in values) / len(values))
                threshold = max(45, noise * 2.5)
                elapsed += 20
                if rms >= threshold:
                    last_active = time.monotonic()
                    voiced += 20
                    quiet = 0
                else:
                    quiet += 20
                    if not started:
                        noise = 0.95 * noise + 0.05 * rms
                        if quiet >= 200:
                            voiced = 0
                if not started:
                    preroll.append(pcm)
                    # An explicit listen promises capture from the ready tone.
                    # Keep quiet leading words, not just the threshold's last 500ms.
                    # This remains bounded by the per-turn no-speech/12s limits.
                    if not forced:
                        preroll = preroll[-25:]
                    if voiced >= 160:
                        started = True
                        speech_started = time.monotonic()
                        logging.info(
                            "M6 speech gate: wait_ms=%.1f rms=%.1f threshold=%.1f noise=%.1f",
                            (speech_started - began) * 1000,
                            rms,
                            threshold,
                            noise,
                        )
                        chunks.extend(preroll)
                        with self.lock:
                            self.phase = "listening" if forced else "checking_wake"
                else:
                    chunks.append(pcm)
                if started and quiet >= self.silence_ms:
                    break
                if not started and elapsed >= (
                    getattr(self, "active_no_speech_ms", self.no_speech_ms) if forced else 7000
                ):
                    return b""
            if not started:
                return b""
            ended = time.monotonic()
            self.capture_metrics = dict(
                capture_ms=round((ended - began) * 1000),
                speech_to_submit_ms=round((ended - (speech_started or began)) * 1000),
                quiet_wait_ms=round((ended - (last_active or ended)) * 1000),
                audio_ms=len(b"".join(chunks)) // 32,
                retained_from_ready=forced,
                continuous_capture=bool(self.continuous),
                capture_pid=self.continuous.pid if self.continuous else None,
                capture_id=self.capture_id,
                silence_gate_ms=self.silence_ms,
                endpoint="silence" if quiet >= self.silence_ms else "limit",
            )
            logging.info("M6 capture: %s", self.capture_metrics)
            output = io.BytesIO()
            with wave.open(output, "wb") as wav:
                wav.setnchannels(1)
                wav.setsampwidth(2)
                wav.setframerate(16000)
                wav.writeframes(b"".join(chunks))
            return output.getvalue()
        finally:
            if proc is not None:
                if proc.poll() is None:
                    proc.terminate()
                try:
                    proc.wait(timeout=2)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()
                proc.stdout.close()
                with self.lock:
                    if self.proc is proc:
                        self.proc = None

    def _event(self, kind, **fields):
        self.event_time = time.monotonic()
        self.sequence += 1
        self.pending = dict(id=self.sequence, type=kind, **fields)
        self.phase = "waiting"

    def _run(self):
        while True:
            time.sleep(0.05)
            with self.lock:
                if not self._eligible():
                    if self.music and time.monotonic() >= self.expires and self.music.playing:
                        self.music.command({"action": "pause"})
                    continue
                if self.keyword and not self.forced:
                    self.phase = "armed"
                    continue
                epoch, owner, forced = self.epoch, self.owner, self.forced
                self.capture_id += 1
                self.phase = "armed"
            try:
                audio = self._capture(epoch, forced)
                if audio is None:
                    continue
                with self.lock:
                    if epoch != self.epoch or not self._eligible():
                        continue
                    if not audio:
                        if forced:
                            self.forced = False
                            self._event("silence")
                        continue
                    self.phase = "transcribing" if forced else "checking_wake"
                if forced:
                    self.cue(False, epoch)
                item = self.service.sessions.get(owner)
                turn = self.service._reserve(item)
                begin = time.monotonic()
                try:
                    text = self.service.client.transcribe(audio, "m6.wav", "en")["text"]
                    if forced:
                        self._save_armed_diagnostic(audio, text)
                finally:
                    self.service._release(turn)
                with self.lock:
                    if epoch != self.epoch or not self._eligible():
                        continue
                    logging.info(
                        "M6 ASR: ms=%.1f wake=%s forced=%s chars=%s capture=%s",
                        (time.monotonic() - begin) * 1000,
                        wake_command(text) is not None,
                        forced,
                        len(text),
                        self.capture_metrics,
                    )
                    command = wake_command(text)
                    if not forced:
                        logging.info(
                            "M6 wake recognition: capture=%s accepted=%s text=%r",
                            self.capture_id,
                            command is not None,
                            text[:160],
                        )
                    if forced and command is None:
                        command = text.strip()
                    if command is not None:
                        # The ready cue belongs to the next capture's first PCM,
                        # not wake recognition (the microphone is closed here).
                        self.forced = False
                        self._event(
                            "command",
                            text=command,
                            stt_ms=round((time.monotonic() - begin) * 1000),
                            capture_metrics=dict(self.capture_metrics),
                        )
                    self.error = ""
            except Exception as exc:
                with self.lock:
                    if epoch != self.epoch:
                        # Intentional stop/re-arm can close arecord's pipe. It is
                        # not a device failure and must not delay the new capture.
                        continue
                    if epoch == self.epoch:
                        self.error = str(exc)
                        self.phase = "error"
                        if forced:
                            self.forced = False
                            self._event("error", message=str(exc))
                time.sleep(1)

    def _save_armed_diagnostic(self, audio, text):
        """Explicit, bounded diagnostic only; never records background wake audio."""
        import json
        from pathlib import Path

        directory = os.getenv("NEATRIDE_AUDIO_DIAGNOSTICS")
        if not directory:
            return
        root = Path(directory)
        arm = root / "remaining"
        try:
            remaining = int(arm.read_text())
            if not 1 <= remaining <= 2:
                return
            arm.write_text(str(remaining - 1))
            stem = root / ("capture-%s" % self.capture_id)
            for path, data in (
                (stem.with_suffix(".wav"), audio),
                (
                    stem.with_suffix(".json"),
                    json.dumps(
                        dict(
                            capture_id=self.capture_id,
                            transcript=text,
                            metrics=self.capture_metrics,
                        ),
                        indent=2,
                    ).encode(),
                ),
            ):
                fd = os.open(str(path), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, "wb") as out:
                    out.write(data)
            logging.info(
                "M6 diagnostic saved: capture=%s remaining=%s", self.capture_id, remaining - 1
            )
        except FileNotFoundError:
            pass
        except (OSError, ValueError):
            logging.exception("M6 diagnostic save failed")

    def cue(self, start, epoch):
        # Suppress the ready cue only when explicitly configured.
        if start and os.getenv("NEATRIDE_READY_TONE", "true").lower() == "false":
            return
        if not self.sounds or self.volume <= 0:
            return

        def play():
            with self.output_lock:
                with self.lock:
                    if epoch != self.epoch or self.playing or time.monotonic() >= self.expires:
                        return
                rate = 48000
                count = int(rate * 0.07)
                frequency = 880 if start else 660
                samples = array.array(
                    "h",
                    (
                        int(
                            4800
                            * self.volume
                            * math.sin(math.pi * i / count) ** 2
                            * math.sin(2 * math.pi * frequency * i / rate)
                        )
                        for i in range(count)
                    ),
                )
                output = io.BytesIO()
                with wave.open(output, "wb") as wav:
                    wav.setnchannels(1)
                    wav.setsampwidth(2)
                    wav.setframerate(rate)
                    wav.writeframes(samples.tobytes())
                try:
                    subprocess.run(
                        ["aplay", "-q", "-D", self.output_device],
                        input=output.getvalue(),
                        timeout=2,
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                        check=True,
                    )
                except (OSError, subprocess.SubprocessError):
                    logging.warning("M6 listening cue failed")

        threading.Thread(target=play, daemon=True, name="m6-cue").start()

    def store_audio(self, owner, audio, synthesis_ms, revision=None):
        with self.lock:
            if owner != self.owner or time.monotonic() >= self.expires:
                raise ServiceError("M6 audio session expired", 409)
            if self.barge_pending:
                raise ServiceError("Speech interrupted by user", 409, code="audio_interrupted")
            if revision is not None and revision != self.speech_revision:
                raise ServiceError("Speech generation was cancelled", 409, code="audio_interrupted")
            if len(self.prepared) >= 3:
                raise ServiceError("M6 speech buffer full", 409)
            token = uuid.uuid4().hex
            self.prepared[token] = (time.monotonic(), owner, audio, synthesis_ms)
            return dict(token=token, synthesis_ms=synthesis_ms)

    def play_prepared(self, owner, token):
        with self.lock:
            item = self.prepared.get(token)
            if not item or item[1] != owner or time.monotonic() - item[0] >= 60:
                if self.barge_pending:
                    raise ServiceError("Speech interrupted by user", 409, code="audio_interrupted")
                raise ServiceError("Prepared speech expired or cancelled", 409)
            self.prepared.pop(token)
        buffer_ms = (time.monotonic() - item[0]) * 1000
        playback = self.playback(owner, item[2]) or {}
        result = dict(synthesis_ms=item[3], prepared_wait_ms=round(buffer_ms, 2), **playback)
        logging.info("M6 prepared playback: %s", result)
        return result

    def playback(self, owner, audio, revision=None):
        started = time.monotonic()
        with self.lock:
            if self.owner != owner or time.monotonic() >= self.expires:
                raise ServiceError("M6 audio session expired", 409)
            if self.barge_pending:
                raise ServiceError("Speech interrupted by user", 409, code="audio_interrupted")
            requested_revision = self.speech_revision if revision is None else revision
            deadline = time.monotonic() + 90
            while self.playing:
                if owner != self.owner or time.monotonic() >= self.expires:
                    raise ServiceError("M6 audio session expired", 409)
                if self.barge_pending or requested_revision != self.speech_revision:
                    raise ServiceError("Speech interrupted by user", 409, code="audio_interrupted")
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise ServiceError("M6 speaker did not become ready", 503)
                self.playback_done.wait(min(0.1, remaining))
            if requested_revision != self.speech_revision or self.barge_pending:
                raise ServiceError("Speech interrupted by user", 409, code="audio_interrupted")
            if owner != self.owner or time.monotonic() >= self.expires:
                raise ServiceError("M6 audio session expired", 409)
            self.playing = True
            self._interrupt()
            play_epoch = self.epoch
        try:
            # Apply tablet volume without sending audio through the tablet.
            with wave.open(io.BytesIO(audio), "rb") as wav:
                params = wav.getparams()
                frames = wav.readframes(wav.getnframes())
            if params.sampwidth == 2:
                # Vectorized gain avoids walking every sample in Python before playback.
                import numpy as np

                samples = (
                    np.frombuffer(frames, dtype="<i2").astype(np.float64) * self.volume
                ).astype("<i2")
                output = io.BytesIO()
                with wave.open(output, "wb") as wav:
                    wav.setparams(params)
                    wav.writeframes(samples.tobytes())
                audio = output.getvalue()
            with self.output_lock:
                output_lock_ms = (time.monotonic() - started) * 1000
                with self.lock:
                    if (
                        play_epoch != self.epoch
                        or self.owner != owner
                        or time.monotonic() >= self.expires
                    ):
                        raise ServiceError("M6 playback cancelled", 409, code="audio_interrupted")
                    proc = subprocess.Popen(
                        ["aplay", "-q", "-D", self.output_device],
                        stdin=subprocess.PIPE,
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.PIPE,
                    )
                    self.play_proc = proc
                    launch_ms = (time.monotonic() - started) * 1000
                try:
                    proc.communicate(audio, timeout=90)
                    if proc.returncode:
                        if requested_revision != self.speech_revision:
                            raise ServiceError(
                                "Speech interrupted by user", 409, code="audio_interrupted"
                            )
                        raise RuntimeError("M6 player exited unexpectedly")
                    return dict(
                        output_lock_and_prepare_ms=round(output_lock_ms, 2),
                        player_launch_ms=round(launch_ms, 2),
                        playback_total_ms=round((time.monotonic() - started) * 1000, 2),
                        audio_duration_ms=round(params.nframes / params.framerate * 1000, 2),
                    )
                finally:
                    if proc.poll() is None:
                        proc.kill()
                        proc.communicate()
        except (subprocess.SubprocessError, OSError, RuntimeError, wave.Error) as exc:
            raise ServiceError("M6 playback failed or stopped", 503) from exc
        finally:
            with self.lock:
                self.play_proc = None
                self.playing = False
                self.playback_done.notify_all()
                self.phase = "off"
