"""HTTP boundary. Both NeatRide-compatible and browser routes use one coordinator."""

import json
import logging
import os
import hashlib
import uuid
from pathlib import Path
import queue
import time
from flask import Flask, Response, g, jsonify, request, send_from_directory, stream_with_context
from werkzeug.exceptions import HTTPException
from .camera import Camera, Frame
from .config import Config
from .coordinator import Coordinator
from .errors import ServiceError
from .messages import validate_turn
from .neat_client import NeatClient
from .speech import PiperSpeech, KokoroSpeech


def create_app(config=None, client=None, camera=None, speech=None):
    config = config or Config.from_env()
    web = Path(__file__).with_name("web")
    app = Flask(__name__, static_folder=str(web), static_url_path="/static")
    app.config["MAX_CONTENT_LENGTH"] = 20 * 1024 * 1024
    sample_root = os.getenv("NEATRIDE_PARKING_SAMPLES", "")
    samples = {}
    if sample_root:
        root = Path(sample_root).resolve()
        for index, entry in enumerate(json.loads((root / "cases.json").read_text())):
            path = (root / entry["image"]).resolve()
            if root not in path.parents:
                raise ValueError("Sample image must stay within sample directory")
            image = path.read_bytes()
            if hashlib.sha256(image).hexdigest() != entry["image_sha256"]:
                raise ValueError("Parking sample checksum mismatch")
            samples[str(index)] = image
    service = Coordinator(config, client or NeatClient(config), camera or Camera(config))
    app.extensions["neatride"] = service
    if speech is None:
        speech = PiperSpeech(config.piper_model)
        if os.getenv("NEATRIDE_KOKORO_URL"):
            speech = KokoroSpeech(os.environ["NEATRIDE_KOKORO_URL"], speech)
    app.extensions["speech"] = speech
    from .device_audio import DeviceAudio

    audio_device = os.getenv("NEATRIDE_DEVICE_AUDIO", "")
    if audio_device and config.piper_model:
        # Pay model/session initialization before accepting demo requests.
        warm_voice = (
            "default"
            if isinstance(speech, KokoroSpeech)
            else os.getenv("NEATRIDE_PIPER_WARM_VOICE", "cori")
        )
        available = {item["id"] for item in speech.available_voices()}
        if warm_voice not in available:
            warm_voice = "default"
        warm_started = time.monotonic()
        speech.synthesize("Ready.", warm_voice)
        logging.info(
            "M6 TTS ready: engine=%s voice=%s startup_warm_ms=%.1f",
            type(speech).__name__,
            warm_voice,
            (time.monotonic() - warm_started) * 1000,
        )
    device_audio = DeviceAudio(service, audio_device) if audio_device else None
    app.extensions["device_audio"] = device_audio

    @app.post("/api/device-audio")
    def device_audio_state():
        if not device_audio:
            raise ServiceError("Devkit microphone is disabled", 404)
        data = body()
        return jsonify(
            device_audio.heartbeat(
                session(data).id,
                data.get("enabled", False),
                data.get("available", False),
                data.get("ack", 0),
                data.get("sounds", True),
                data.get("volume", 0.65),
                data.get("barge_in", False),
                data.get("responding", False),
            )
        )

    @app.post("/api/device-audio/music")
    def device_audio_music():
        if not device_audio or not device_audio.music:
            raise ServiceError("Devkit music is disabled", 404)
        if session().id != device_audio.owner:
            raise ServiceError("Connect to M6 audio first", 409)
        return jsonify(device_audio.music.command(body()))

    @app.post("/api/device-audio/listen")
    def device_audio_listen():
        if not device_audio:
            raise ServiceError("Devkit microphone is disabled", 404)
        device_audio.listen(session().id, wait_ready=True, no_speech_ms=body().get("no_speech_ms"))
        return jsonify(status="listening")

    @app.post("/api/device-audio/stop")
    def device_audio_stop():
        if device_audio:
            device_audio.stop(session().id)
        return jsonify(status="stopped")

    @app.before_request
    def start_request_timer():
        g.request_started = time.monotonic()

    @app.errorhandler(ServiceError)
    def service_error(exc):
        return jsonify(error=str(exc), **({"code": exc.code} if exc.code else {})), exc.status

    @app.errorhandler(HTTPException)
    def http_error(exc):
        return jsonify(error=exc.description), exc.code

    @app.errorhandler(Exception)
    def unexpected(exc):
        logging.exception("Unhandled API error")
        return jsonify(error="Internal application error; see server logs"), 500

    def body():
        value = request.get_json()
        if not isinstance(value, dict):
            raise ServiceError("Request body must be a JSON object")
        return value

    def session(data=None):
        supplied = (data or {}).get("session_id")
        header = request.headers.get("X-NeatRide-Session")
        if supplied and header and supplied != header:
            raise ServiceError("Conflicting session IDs")
        return service.sessions.get(header or supplied or "neatride")

    @app.get("/")
    def index():
        return send_from_directory(web, "index.html")

    @app.get("/health")
    def health():
        return jsonify(status="ok", service="neatride", camera=service.camera.status())

    @app.get("/ready")
    @app.get("/v1/models")
    def models():
        result = service.client.models()
        if request.path == "/ready":
            ids = {m["id"] for m in result.get("data", [])}
            missing = {config.model} - ids
            if missing:
                raise ServiceError("Neat chat model not registered: " + ", ".join(missing), 503)
            return jsonify(
                status="ready",
                models=sorted(ids),
                asr_enabled=config.asr_enabled,
                asr_ready=config.asr_enabled and config.asr_model in ids,
            )
        return jsonify(result)

    @app.post("/api/sessions")
    def new_session():
        with service.lock:
            protected = {service.active.session_id} if service.active else set()
            return jsonify(service.state(service.sessions.create(protected))), 201

    @app.delete("/api/session")
    def delete_session():
        item = session()
        with service.lock, service.sessions.lock:
            if service.active and service.active.session_id == item.id:
                raise ServiceError("Cancel and wait for this session before deleting it", 409)
            service.sessions.items.pop(item.id, None)
        return jsonify(status="deleted")

    @app.get("/api/state")
    @app.get("/api/lora")
    def state():
        result = service.state(session())
        result["camera"] = service.camera.status()
        result["capabilities"] = {
            "asr_enabled": config.asr_enabled,
            "tts_enabled": bool(speech.available_voices()),
            "parking_adapter": config.adapter in ("parking_assist", "parking_occupancy"),
            "parking_adapter_name": config.adapter,
            "parking_samples": bool(samples),
            "device_audio": bool(device_audio),
            "device_music": bool(device_audio and device_audio.music),
        }
        return jsonify(result)

    @app.post("/api/mode")
    def mode():
        data = body()
        return jsonify(service.set_mode(session(data), data.get("mode")))

    @app.post("/api/lora")
    def lora():
        data = body()
        if not isinstance(data.get("enabled"), bool):
            raise ServiceError("enabled must be boolean")
        return jsonify(
            service.set_mode(session(data), "learning" if data["enabled"] else "assistant")
        )

    @app.get("/api/camera/status")
    def camera_status():
        return jsonify(service.camera.status())

    @app.get("/api/camera/live")
    def live_frame():
        # Preview reads the shared camera, never changes a session's selected frame.
        session()
        latest = service.camera.snapshot()
        return Response(
            latest.jpeg,
            mimetype="image/jpeg",
            headers={
                "Cache-Control": "no-store",
                "X-Frame-ID": latest.id,
                "X-Frame-Received-At": str(latest.received_at),
            },
        )

    @app.get("/api/camera/stream")
    def camera_stream():
        session()
        first = service.camera.snapshot()

        def frames():
            current, previous = first, None
            while True:
                if current.id != previous:
                    yield (
                        b"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                        + str(len(current.jpeg)).encode("ascii")
                        + b"\r\n\r\n"
                        + current.jpeg
                        + b"\r\n"
                    )
                    previous = current.id
                # Sample the shared latest frame. Never queue old frames per viewer.
                time.sleep(1 / 15)
                try:
                    current = service.camera.snapshot()
                except ServiceError:
                    return

        return Response(
            frames(),
            content_type="multipart/x-mixed-replace; boundary=frame",
            headers={"Cache-Control": "no-store", "X-Accel-Buffering": "no"},
        )

    @app.post("/api/camera/start")
    def camera_start():
        service.camera.start()
        return jsonify(service.camera.status())

    @app.post("/api/camera/stop")
    def camera_stop():
        with service.lock:
            if service.active:
                raise ServiceError(
                    "Wait for the active turn before stopping the shared camera", 409
                )
            service.camera.close()
        return jsonify(service.camera.status())

    @app.get("/api/parking/samples")
    def parking_samples():
        session()
        return jsonify(
            samples=[
                {
                    "id": key,
                    "label": f"Parking sample {int(key) + 1:02}",
                    "image_url": f"/api/parking/samples/{key}/image",
                }
                for key in samples
            ]
        )

    @app.get("/api/parking/samples/<sample_id>/image")
    def parking_sample_image(sample_id):
        session()
        if sample_id not in samples:
            raise ServiceError("Unknown parking sample", 404)
        return Response(
            samples[sample_id],
            mimetype="image/jpeg",
            headers={"Cache-Control": "private, max-age=3600"},
        )

    @app.post("/api/parking/sample")
    def select_parking_sample():
        data = body()
        item = session(data)
        sample_id = data.get("id")
        if not isinstance(sample_id, str) or sample_id not in samples:
            raise ServiceError("Unknown parking sample", 404)
        enabled = data.get("adapter", True)
        if not isinstance(enabled, bool):
            raise ServiceError("adapter must be boolean")
        if enabled and config.adapter not in ("parking_assist", "parking_occupancy"):
            raise ServiceError("Parking adapter is not configured", 409)
        # One shared model lease covers switching and frame replacement. No racing turn.
        turn = service._reserve(item)
        try:
            mode = "learning" if enabled else "vision"
            service._adapter(mode, force=True)
            frame = Frame(
                "sample-" + sample_id + "-" + uuid.uuid4().hex,
                time.time(),
                time.monotonic(),
                samples[sample_id],
            )
            with service.lock:
                service._remember_mode(item, mode)
                item.history = []  # A/B comparisons must not inherit another model's answer.
                service.pin_frame(item, frame)
            return jsonify(
                **frame.metadata(),
                image_url="/api/camera/frame",
                sample_id=sample_id,
                adapter=enabled,
                state=service.state(item),
            )
        finally:
            service._release(turn)

    @app.post("/api/camera/snapshot")
    def snapshot():
        data = body()
        item = session(data)
        frame = service.camera.snapshot()
        with service.lock:
            if service.active and service.active.session_id == item.id:
                raise ServiceError("Wait for this turn before replacing its selected frame", 409)
            service._expire_context(item)
            service.pin_frame(item, frame)
        return jsonify(**frame.metadata(), image_url="/api/camera/frame")

    @app.delete("/api/camera/frame")
    def clear_frame():
        item = session()
        with service.lock:
            if service.active and service.active.session_id == item.id:
                raise ServiceError("Wait for this turn before clearing its selected frame", 409)
            service.retire_frame(item)
        return jsonify(status="cleared")

    @app.get("/api/camera/frame")
    def frame():
        with service.lock:
            item = session()
            service._expire_context(item)
            selected = item.frame
        if not selected:
            raise ServiceError("No selected camera frame", 404)
        if request.args.get("frame_id") and request.args["frame_id"] != selected.id:
            raise ServiceError("Selected frame has changed; capture again", 409)
        return Response(
            selected.jpeg,
            mimetype="image/jpeg",
            headers={
                "Cache-Control": "no-store",
                "X-Frame-ID": selected.id,
                "X-Frame-Received-At": str(selected.received_at),
            },
        )

    @app.post("/stop")
    @app.post("/api/stop")
    def stop():
        data = body() if request.is_json else {}
        return jsonify(service.cancel(session(data), data.get("request_id")))

    @app.post("/clear-history")
    def clear():
        item = session()
        with service.lock:
            if service.active and service.active.session_id == item.id:
                raise ServiceError("Stop the active turn before clearing history", 409)
            item.history.clear()
            item.frame = item.last_turn = None
            item.context_expired = True
        return jsonify(status="cleared")

    @app.route("/system-prompt", methods=["GET", "POST"])
    def prompt():
        data = body() if request.method == "POST" else {}
        item = session(data)
        with service.lock:
            if request.method == "POST":
                value = data.get("system_prompt")
                if not isinstance(value, str):
                    raise ServiceError("system_prompt must be a string")
                if service.active and service.active.session_id == item.id:
                    raise ServiceError("Wait for the active turn before changing its prompt", 409)
                item.system_prompt = value or None
                item.history.clear()
            return jsonify(system_prompt=item.system_prompt or "")

    def events(turn, item):
        terminal = False
        try:
            while True:
                try:
                    event = turn.events.get(timeout=0.2)
                except queue.Empty:
                    if turn.done.is_set():
                        if turn.cancelled.is_set():
                            yield {
                                "type": "turn_cancelled",
                                "request_id": turn.id,
                                "session_id": item.id,
                            }
                        break
                    continue
                terminal = event["type"] in ("turn_completed", "turn_failed")
                yield event
                if terminal:
                    break
        finally:
            if not terminal and not turn.done.is_set():
                # A client disconnect must not free the device for another request early.
                try:
                    service.cancel(item, turn.id)
                except Exception:
                    logging.exception("Cancellation after disconnect failed: %s", turn.id)

    def response_for(data, item, audio=None, openai=False):
        data["_http_started"] = g.request_started
        data["_request_bytes"] = request.content_length or 0
        turn = service.start(item, data, audio)
        created = int(time.time())
        if not data.get("stream", True):
            output, reason, extra = [], "stop", {}
            for event in events(turn, item):
                if event["type"] == "response_delta":
                    output.append(event["text"])
                elif event["type"] == "turn_failed":
                    return jsonify(error=event["error"], request_id=turn.id), event["status"]
                elif event["type"] == "turn_cancelled":
                    return jsonify(error="Turn cancelled", request_id=turn.id), 409
                elif event["type"] == "turn_completed":
                    reason = event["finish_reason"]
                    extra.update(event.get("metrics", {}))
                elif event["type"] == "transcript_ready":
                    extra["transcript"] = event["text"]
            return jsonify(
                id=turn.id,
                request_id=turn.id,
                session_id=item.id,
                created=created,
                object="chat.completion",
                model=config.model,
                metrics=extra,
                choices=[
                    {
                        "index": 0,
                        "message": {"role": "assistant", "content": "".join(output)},
                        "finish_reason": reason,
                    }
                ],
            )

        def stream():
            for event in events(turn, item):
                if not openai:
                    yield "data: " + json.dumps(event) + "\n\n"
                    continue
                if event["type"] == "response_delta":
                    choice = {
                        "index": 0,
                        "delta": {"content": event["text"]},
                        "finish_reason": None,
                    }
                elif event["type"] == "turn_completed":
                    choice = {"index": 0, "delta": {}, "finish_reason": event["finish_reason"]}
                elif event["type"] in ("turn_failed", "turn_cancelled"):
                    yield (
                        "data: "
                        + json.dumps(
                            {"error": event.get("error", "Turn cancelled"), "request_id": turn.id}
                        )
                        + "\n\n"
                    )
                    continue
                else:
                    continue
                yield (
                    "data: "
                    + json.dumps(
                        {
                            "id": turn.id,
                            "object": "chat.completion.chunk",
                            "created": created,
                            "model": config.model,
                            "choices": [choice],
                        }
                    )
                    + "\n\n"
                )
            if openai:
                yield "data: [DONE]\n\n"

        return Response(
            stream_with_context(stream()),
            mimetype="text/event-stream",
            headers={
                "Cache-Control": "no-cache",
                "X-Accel-Buffering": "no",
                "X-Request-ID": turn.id,
                "X-NeatRide-Session": item.id,
            },
        )

    @app.post("/api/turns")
    @app.post("/v1/chat/completions")
    @app.post("/chat/completions")
    def chat():
        data = validate_turn(body())
        return response_for(data, session(data), openai=request.path != "/api/turns")

    @app.post("/upload")
    def upload():
        # Compatibility form route, now sharing task/adapter/history handling.
        data = {
            "text": request.form.get("textchat", ""),
            "stream": request.form.get("stream", "true") == "true",
            "use_camera": request.form.get("use_camera", "false") == "true",
        }
        if request.form.get("frame_id"):
            data["frame_id"] = request.form["frame_id"]
        audio = request.files.get("audio_data")
        if audio and not config.asr_enabled:
            raise ServiceError("Local Whisper is deferred; send text from NeatRide instead", 503)
        image = request.files.get("image_data")
        if image:
            import base64

            if image.mimetype not in ("image/jpeg", "image/png", "image/webp"):
                raise ServiceError("Upload a JPEG, PNG, or WebP image")
            data["messages"] = [
                {
                    "role": "user",
                    "content": [
                        {"type": "text", "text": data["text"]},
                        {
                            "type": "image_url",
                            "image_url": {
                                "url": f"data:{image.mimetype};base64,"
                                + base64.b64encode(image.read()).decode()
                            },
                        },
                    ],
                }
            ]
        if audio:
            # Placeholder passes request validation; worker replaces it with the transcript.
            data["text"] = data["text"] or "Transcribe my question"
        data = validate_turn(data)
        return response_for(
            data,
            session(),
            (audio.read(), audio.filename or "audio.webm", request.form.get("language", "auto"))
            if audio
            else None,
        )

    @app.get("/v1/audio/voices")
    def voices():
        return jsonify(voices=speech.available_voices(), styles=["Natural", "Relaxed", "Brisk"])

    @app.post("/v1/audio/speech")
    @app.post("/audio/speech")
    def synthesize():
        data = body()
        text = data.get("input")
        if not isinstance(text, str) or not text.strip() or len(text) > 2000:
            raise ServiceError("input must contain 1–2000 characters of speech text")
        if data.get("response_format", "wav") != "wav":
            raise ServiceError("Local speech supports response_format=wav")
        allowed_voices = (
            "default",
            *PiperSpeech.VOICE_FILES,
            *(("af_bella", "af_heart") if isinstance(speech, KokoroSpeech) else ()),
        )
        allowed_models = (
            ("auto", "piper", "kokoro") if isinstance(speech, KokoroSpeech) else ("auto", "piper")
        )
        if (
            data.get("model", "auto") not in allowed_models
            or data.get("voice", "default") not in allowed_voices
        ):
            raise ServiceError("Use a voice listed by /v1/audio/voices")
        started = time.monotonic()
        speed, style, voice = (
            data.get("speed", 1.0),
            data.get("style", "Natural"),
            data.get("voice", "default"),
        )
        if (
            isinstance(speed, bool)
            or not isinstance(speed, (int, float))
            or not 0.75 <= speed <= 1.25
        ):
            raise ServiceError("speed must be between 0.75 and 1.25", 400)
        if style not in ("Natural", "Relaxed", "Brisk"):
            raise ServiceError("Unknown speaking style", 400)
        reservation = None
        queue_started = time.monotonic()
        if isinstance(speech, KokoroSpeech) and speech.uses_mla(voice):
            # Do not contend with Gemma/Whisper on MLA. Wait for generation to
            # finish, then own the same reservation used by inference requests.
            while reservation is None:
                try:
                    reservation = service._reserve(session())
                except ServiceError as exc:
                    if exc.status != 409 or time.monotonic() - queue_started > 30:
                        raise
                    time.sleep(0.02)
        queue_ms = (time.monotonic() - queue_started) * 1000
        synthesis_started = time.monotonic()
        try:
            audio = (
                speech.synthesize(text.strip())
                if (voice, speed, style) == ("default", 1.0, "Natural")
                else speech.synthesize(text.strip(), voice, speed, style)
            )
        finally:
            if reservation is not None:
                service._release(reservation)
        logging.info(
            "TTS timing: engine=%s voice=%s queue_ms=%.2f synthesis_ms=%.2f",
            type(speech).__name__,
            voice,
            queue_ms,
            (time.monotonic() - synthesis_started) * 1000,
        )
        return Response(
            audio,
            mimetype="audio/wav",
            headers={
                "Cache-Control": "no-store",
                "X-Synthesis-Ms": str(round((time.monotonic() - started) * 1000, 2)),
            },
        )

    @app.post("/api/device-audio/speech/prepare")
    def device_audio_prepare():
        if not device_audio:
            raise ServiceError("Devkit microphone is disabled", 404)
        owner = session().id
        revision = device_audio.speech_revision
        response = synthesize()
        return jsonify(
            device_audio.store_audio(
                owner, response.get_data(), float(response.headers["X-Synthesis-Ms"]), revision
            )
        )

    @app.post("/api/device-audio/speech/play")
    def device_audio_play():
        if not device_audio:
            raise ServiceError("Devkit microphone is disabled", 404)
        return jsonify(device_audio.play_prepared(session().id, body().get("token")))

    @app.post("/api/device-audio/speech")
    def device_audio_speech():
        if not device_audio:
            raise ServiceError("Devkit microphone is disabled", 404)
        owner = session().id
        revision = device_audio.speech_revision
        response = synthesize()
        started = time.monotonic()
        device_audio.playback(owner, response.get_data(), revision)
        logging.info(
            "M6 reply audio: synthesis_ms=%s playback_ms=%.1f",
            response.headers["X-Synthesis-Ms"],
            (time.monotonic() - started) * 1000,
        )
        return jsonify(
            synthesis_ms=float(response.headers["X-Synthesis-Ms"]),
            playback_ms=round((time.monotonic() - started) * 1000),
        )

    @app.post("/v1/audio/transcriptions")
    @app.post("/audio/transcriptions")
    def transcribe():
        if not config.asr_enabled:
            raise ServiceError("Local Whisper is deferred; send text from NeatRide instead", 503)
        audio = request.files.get("file")
        if not audio:
            raise ServiceError("Provide multipart file")
        item = session()
        turn = service._reserve(item)
        turn.phase = "transcribing"
        try:
            result = service.client.transcribe(
                audio.read(), audio.filename or "audio.webm", request.form.get("language", "auto")
            )
            if turn.cancelled.is_set():
                raise ServiceError("Transcription cancelled", 409)
            return jsonify(result)
        finally:
            service._release(turn)

    return app
