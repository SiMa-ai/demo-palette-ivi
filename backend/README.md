# Palette IVI backend

Run the model server and Palette IVI API on Modalix. The backend handles conversation
context, optional devkit audio and camera input. The tablet connects on port 5001.
See the [demo overview](../README.md) for screenshots and the end-to-end setup.

## 1. Prepare the devkit

Use a 32 GB Modalix with NVMe, SDK 3.0-compatible runtime and Neat Library bindings.
Python 3.11+ is required. From this directory:

```sh
python3 -m venv --system-site-packages .venv
. .venv/bin/activate
python -m pip install -r requirements.txt
python -c 'import pyneat; print(pyneat.genai.GenAIServer)'
cp config/neatride.env.example .env
```

Use the SDK-supported interpreter. If Neat lives in a separate environment, set
`PYNEAT_PYTHON` in `.env`. Configuration files are sourced as shell code; use trusted
files only and keep the populated `.env` private.

## 2. Configure models and devices

Obtain the compatible model and variant from the
[SiMa Model Browser](https://developer.sima.ai/models/). Use its download instructions
and **Copy CLI command** for model folders. Models are not bundled with the source.

Edit `.env`:

| Setting | Value to supply |
| --- | --- |
| `NEATRIDE_MODEL_PATH` | Gemma4 deployment containing `devkit/vlm_config.json` |
| `NEATRIDE_ADAPTER` | Adapter name included in that deployment, or empty for base model |
| `WHISPER_MODEL_PATH` | Validated ASR deployment with `whisper_config.json`; empty disables ASR |
| `NEATRIDE_KOKORO_BUNDLE` | Installed Kokoro-SiMa bundle containing `engine.py` and `serve.py` |
| `NEATRIDE_DEVICE_AUDIO` / `NEATRIDE_DEVICE_OUTPUT` | Stable ALSA capture/playback names, such as `plughw:CARD=AIMICM6,DEV=0` |
| `NEATRIDE_DEVICE_WAKE_DIR` | Devkit wake and VAD artifact directory |
| `NEATRIDE_CAMERA_DEVICE` | Optional stable camera path under `/dev/v4l/by-id/` |

The reference Gemma4 artifact uses mixed INT8/INT4 and a matching action/chat
template. Exact model/adapter compatibility is still under validation. **Whisper
small is deprecated**; no replacement is selected by default. Voice testing needs
a validated replacement compatible with the backend's current Whisper interface.

For devkit wake detection, install `requirements-device-wake.txt` and supply
`encoder.onnx`, `decoder.onnx`, `joiner.onnx`, `tokens.txt`, `keywords.txt` and
`silero_vad.onnx`. Install ALSA `arecord`/`aplay`. Configure the Kokoro bundle using
its own dependency instructions. Camera capture requires GStreamer with V4L2,
video conversion and TCP plugins; match camera dimensions to the server settings.

## 3. Start and check

Run each configured component in a separate terminal, using the appropriate
Python environment:

```sh
bash scripts/start-speech.sh        # optional Kokoro service
bash scripts/start-camera.sh        # optional USB camera sender
bash scripts/start-demo.sh          # model server and Palette IVI API
```

Use `bash scripts/start-demo.sh --check` to inspect commands without loading models.
Then verify on the devkit:

```sh
curl -fsS http://127.0.0.1:9998/v1/models
curl -fsS http://127.0.0.1:5001/ready
```

For voice use, confirm ASR readiness and device-audio availability before connecting
the tablet. Logs are in `.runtime/`. Ctrl-C stops the processes started in each
terminal. These foreground scripts do not configure automatic startup on boot.

| Port | Purpose | Access |
| --- | --- | --- |
| 5001 | Palette IVI client API and diagnostic monitor | Tablet on trusted LAN |
| 9998 | Neat GenAIServer | Loopback |
| 8089 | Kokoro speech | Loopback |
| 6000 | Optional NV12 camera stream | Loopback |

The demo API has no authentication; do not expose it to the Internet. Use
`--bind 127.0.0.1` if remote clients are unnecessary.

## Development checks

```sh
python -m unittest discover -s tests -p 'test_*.py'
node tests/test_companion.js
```

These tests use fake inference endpoints. Validate the actual model, voice,
follow-up and camera behavior on the devkit before demonstrations.
