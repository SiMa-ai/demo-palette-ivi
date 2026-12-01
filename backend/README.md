# NeatRide server

Server startup for the NeatRide automotive assistant on SiMa.ai Modalix (SDK 3.0).
Gemma4 interprets requests; the service manages conversation context, validated
commands, optional camera input and speech. Vehicle actions are simulated.

This component contains the server and a browser diagnostic monitor. The native
Android client is in `../apk/`; model weights are supplied separately.
First-party licensing is pending IT/legal confirmation; this is a review candidate.

## Requirements

- SDK 3.0 Modalix devkit and compatible `pyneat` Python bindings; the reference
  Gemma4 E4B mixed INT8/INT4 deployment was tested on a 32 GB board.
- Python 3.11+ and the deployed model directory containing `devkit/vlm_config.json`.
- Optional speech: compatible deployed ASR model, Kokoro-SiMa bundle, ALSA audio
  device and wake-detector artifacts. Whisper small is deprecated; its replacement
  remains pending validation. ASR and microphone capture are off by default.
- Optional USB camera: GStreamer, V4L2 and a supported YUY2 capture mode.

## Start the server

From the `backend/` directory, use the SDK Python environment so the Neat bindings are available:

```sh
python3 -m venv --system-site-packages .venv
. .venv/bin/activate
python -m pip install -r requirements.txt
python -c 'import pyneat; print(pyneat.genai.GenAIServer)'
cp config/neatride.env.example .env
```

Set `NEATRIDE_MODEL_PATH` in `.env` to the deployed model directory. Leave
`NEATRIDE_ADAPTER` empty unless the model includes the named adapter. The model
must include the matching NeatRide action protocol/chat template; an arbitrary
Gemma4 artifact is not interchangeable. If necessary, set `PYNEAT_PYTHON` to the
interpreter containing the SDK bindings. The configuration is sourced as shell
code: use trusted files only.

```sh
bash scripts/start-demo.sh --check   # inspect commands without loading models
bash scripts/start-demo.sh           # foreground; Ctrl-C stops its child servers
```

In another terminal:

```sh
curl -fsS http://127.0.0.1:9998/v1/models
curl -fsS http://127.0.0.1:5001/ready
```

Port 9998 is the loopback model server; port 5001 is the client API and diagnostic
monitor. Logs are in `.runtime/`. Startup can take time while models load. To load
only the model server, append `--backend-only`. These scripts install no services
and do not start on boot. Use `--bind 127.0.0.1` if remote clients are unnecessary.

## Optional speech and camera

1. Set `WHISPER_MODEL_PATH` to a validated compatible ASR deployment to enable
   speech recognition at startup. The current interface expects Whisper configs.
2. Install the Kokoro-SiMa bundle and its own dependencies separately. Set
   `NEATRIDE_KOKORO_BUNDLE`, then run `bash scripts/start-speech.sh` in another
   terminal. Its endpoint is loopback port 8089; Bella is the reference voice.
3. For device microphone input, install `requirements-device-wake.txt`, configure
   `NEATRIDE_DEVICE_AUDIO` / `NEATRIDE_DEVICE_OUTPUT` with stable ALSA names, and
   supply the wake files in `NEATRIDE_DEVICE_WAKE_DIR`: `encoder.onnx`,
   `decoder.onnx`, `joiner.onnx`, `tokens.txt`, `keywords.txt`, `silero_vad.onnx`.
   ALSA `arecord`/`aplay` must be installed. Restart the demo after configuration.
4. For camera input, configure `NEATRIDE_CAMERA_DEVICE` with its stable device path
   and run `bash scripts/start-camera.sh`. Its raw NV12 stream uses loopback port
   6000. Match capture dimensions with the server configuration.

Stop each optional foreground process with Ctrl-C. Do not expose these APIs to the
Internet: the current demo has no authentication. Keep populated configuration,
recordings, credentials and model weights out of source control.

## Development

```sh
python -m unittest discover -s tests -p 'test_*.py'
node tests/test_companion.js
```

Tests use fake model endpoints; they do not establish accuracy or latency on MLA.
On-device voice, camera and consecutive-turn acceptance remains required before
release. The application package is `neatride_service`; `scripts/` contains startup
helpers and optional model-template configuration. Model-template modifications
must match the chosen artifact and should be validated before deployment.
