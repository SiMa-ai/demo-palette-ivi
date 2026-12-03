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

Use the model setup command instead of manually downloading files and editing
model paths in `.env`. From this directory:

```sh
bash scripts/setup-models.sh --model-id MODEL_ID --model-variant DEPLOYED_VARIANT
```

Choose the compatible deployed model/variant from the
[SiMa Model Browser](https://developer.sima.ai/models/). Setup uses the official
`sima-cli models download` command and its checksum verification; `sima-cli` must
be installed and able to access the selected registry. `--model-branch BRANCH`
selects a catalog branch, and `--model-staging` selects staging. The registry
selects the current build for that model/variant; setup records its returned run
ID and manifest checksum in `models/setup-receipt.json` when supplied by the CLI.
This receipt records the selected build; it does not pin later downloads.

To reuse an already downloaded model:

```sh
bash scripts/setup-models.sh --model-path /path/to/deployed-model
```

With no arguments, setup reuses a valid configured model or detects a single
chat deployment below `models/`. If multiple deployments exist, it asks for an
explicit path. The helper checks for `devkit/vlm_config.json` and writes absolute,
shell-quoted paths to `.env`. Device settings and unrelated configuration are
preserved. Failed downloads or validation leave `.env` unchanged. Existing model
files are not force-replaced, and setup does not start services.

You can configure existing optional voice assets in the same invocation:

```sh
bash scripts/setup-models.sh --model-path /path/to/deployed-model \
  --asr-path /path/to/validated-asr \
  --kokoro-bundle /path/to/kokoro-sima --wake-dir /path/to/wake
```

Optional assets are validated before any configuration is written. Voice assets
are not downloaded automatically. Device-specific ALSA names and the optional
camera path can still be set in `.env`:

| Setting | Value to supply |
| --- | --- |
| `NEATRIDE_DEVICE_AUDIO` / `NEATRIDE_DEVICE_OUTPUT` | Stable ALSA capture/playback names, such as `plughw:CARD=AIMICM6,DEV=0` |
| `NEATRIDE_CAMERA_DEVICE` | Optional stable camera path under `/dev/v4l/by-id/` |
| `NEATRIDE_ADAPTER` | Adapter name included in the selected deployment, or empty for base model |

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
