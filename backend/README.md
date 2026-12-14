# Palette IVI backend

Run Gemma4 and the Palette IVI API on Modalix; connect the tablet to port 5001.
The [demo guide](https://github.com/SiMa-ai/demo-palette-ivi#install-the-demo)
covers package installation and the E4B/E2B options.

## 1. Prepare the devkit

For the published E4B model, use **32 GB Modalix, Platform 3.0.0 and
Neat/LLiMa/PyNeat 0.6.1**, with writable NVMe storage and Python 3.11+.
Follow [SiMa CLI and runtime setup](https://developer.sima.ai/software/getting-started/neat-library/install-or-update)
first. The package installer does not upgrade the platform or model runtime.

After installing the backend package:

```sh
cd "$HOME/.local/share/demo-ivi"
. .venv/bin/activate
python -c 'import pyneat; print(pyneat.genai.GenAIServer)'
```

<details>
<summary>Building from source instead</summary>

Clone the repository and run from `backend/`:

```sh
python3 -m venv --system-site-packages .venv
. .venv/bin/activate
python -m pip install -r requirements.txt
python -c 'import pyneat; print(pyneat.genai.GenAIServer)'
cp config/neatride.env.example .env
```

If the import fails, install the matching PyNeat 0.6.1 wheel into this environment
using SiMa's [PyNeat instructions](https://developer.sima.ai/software/getting-started/neat-library/pyneat).
A virtual environment created from another venv does not automatically inherit
its packages. `PYNEAT_PYTHON` may select a separate interpreter only when it can
import both `pyneat` and `neatride_service`. The package installer handles binding
access for its own `.venv`; normally leave that runtime override unset.

</details>

## 2. Configure models and devices

Download the [compiled E4B model and adapter](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-a16w8-4)
using the pinned command in the [demo guide](https://github.com/SiMa-ai/demo-palette-ivi#2-configure-models-and-start-the-backend).
For the 16 GB lower-bandwidth option, choose the [compiled E2B model and its adapter](https://huggingface.co/simaai/Gemma-4-E2B-it-parking-assist-a16w8-4)
instead. Both include `parking_assist`; the [E4B source LoRA](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-LoRA)
is only needed for recompilation. Keep `devkit/`, `elf_files/` and `npy_files/` together.

After downloading your chosen model, configure it from the backend/runtime directory:

```sh
bash scripts/setup-models.sh \
  --model-path /media/nvme/llima/models/gemma4-e4b-parking-assist
```

Use the E2B directory for the 16 GB configuration. Setup validates the required
configuration files and writes absolute paths to `.env`, preserving device and
unrelated settings.
Without arguments it reuses a valid configured model or detects a single deployment
under `models/`; multiple candidates require `--model-path`. Failed downloads or
validation leave `.env` unchanged. Setup does not start or stop services.

<details>
<summary>Optional: retrieve a model from SiMa's Model Registry</summary>

When a compatible deployment is listed in the [Model Browser](https://developer.sima.ai/models/),
use its model and deployed-variant identifiers:

```sh
bash scripts/setup-models.sh --model-id MODEL_ID --model-variant DEPLOYED_VARIANT
```

This uses `sima-cli models download` and configures the returned directory.
`--model-branch BRANCH` selects the catalog branch. The receipt in
`models/setup-receipt.json` records the selected build, not a pin for future downloads.
Use the pinned Hugging Face downloads above for the published E4B/E2B builds.

</details>

Check these values in `.env`. The helper manages model paths; adapter and device
settings remain explicit:

| Setting | Value |
| --- | --- |
| `NEATRIDE_MODEL_PATH` | `/media/nvme/llima/models/gemma4-e4b-parking-assist`, or the downloaded E2B directory |
| `NEATRIDE_ADAPTER` | `parking_assist` for this deployment |
| `WHISPER_MODEL_PATH` | Compiled ASR deployment; Whisper small 0.6.1 is the E2B option below |
| `NEATRIDE_KOKORO_BUNDLE` | `/media/nvme/llima/models/kokoro-sima` |
| `NEATRIDE_KOKORO_URL` | `http://127.0.0.1:8089` |
| `NEATRIDE_DEVICE_AUDIO` / `NEATRIDE_DEVICE_OUTPUT` | `plughw:CARD=AIMICM6,DEV=0` after voice setup |
| `NEATRIDE_DEVICE_WAKE_DIR` | `models/wake` after the download below |
| `NEATRIDE_CAMERA_DEVICE` | Optional camera path under `/dev/v4l/by-id/` |

Relative paths resolve from this directory, not Python's `site-packages`.
Configuration is sourced as shell code: use trusted files and keep `.env` private.

### Voice setup

Whisper small is the lower-footprint ASR option for the **16 GB E2B configuration**.
It remains compatible with the backend; its recognition quality was
less reliable in demo testing. E4B does not change those transcription limitations.
Use the compiled Neat 0.6.1 artifact below, not a raw Whisper checkpoint.

<details>
<summary>Configure Whisper small, Kokoro, Hey SiMa and USB audio</summary>

**Whisper small.** Download the [Neat 0.6.1 deployment](https://huggingface.co/simaai/whisper-small-a16w8/tree/v0.6.1)
(about 0.9 GB):

```sh
python -m pip install huggingface_hub
hf download simaai/whisper-small-a16w8 \
  --revision 66a2fe18536ba403782c2f4c63af9b72226db960 \
  --local-dir /media/nvme/llima/models/whisper-small-a16w8
```

The directory must contain `devkit/whisper_config.json`. Configure the voice paths
together after the wake download below. `WHISPER_MODEL_PATH` enables ASR on startup;
leave it empty only for testing without voice input.
The new E2B adapter and full voice/vision stack still need a combined DevKit test;
no new 16 GB memory or latency measurements are claimed here.

**Kokoro / Bella.** Download the bundle to NVMe:

```sh
hf download florianvoss/kokoro-sima \
  --revision 6730338c3e3eb1af2d0c0b70f66ec7809c308916 \
  --local-dir /media/nvme/llima/models/kokoro-sima
```

Follow the bundle's [environment setup](https://huggingface.co/florianvoss/kokoro-sima#setup)
to create its `.venv`, install dependencies and matching PyNeat 0.6.1 bindings.
Use that environment for `start-speech.sh`, as shown below. Bella's voice ID is
`af_bella`; no Piper model is required.

**Hey SiMa / Silero VAD.** In the backend environment, install the optional CPU
runtime and fetch the [Sherpa keyword model](https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html)
and [Silero VAD](https://k2-fsa.github.io/sherpa/onnx/vad/silero-vad.html):

```sh
python -m pip install -r requirements-device-wake.txt
mkdir -p models/wake models/wake-download
curl -fL https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2 \
  -o models/wake-download/kws.tar.bz2
tar -xjf models/wake-download/kws.tar.bz2 -C models/wake-download
wake_source=models/wake-download/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20
cp "$wake_source/encoder-epoch-13-avg-2-chunk-8-left-64.int8.onnx" models/wake/encoder.onnx
cp "$wake_source/decoder-epoch-13-avg-2-chunk-8-left-64.onnx" models/wake/decoder.onnx
cp "$wake_source/joiner-epoch-13-avg-2-chunk-8-left-64.int8.onnx" models/wake/joiner.onnx
cp "$wake_source/tokens.txt" models/wake/tokens.txt
cp config/hey-sima-keywords.txt models/wake/keywords.txt
curl -fL https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx \
  -o models/wake/silero_vad.onnx
```

Keep all six files together. The keyword file is specific to this model's tokens.
Wake detection and VAD run on Modalix's CPU; speech recognition and Gemma4 remain
on the DevKit. No tablet microphone model is needed.

With the chat model already selected, configure the downloaded voice components:

```sh
bash scripts/setup-models.sh \
  --asr-path /media/nvme/llima/models/whisper-small-a16w8 \
  --kokoro-bundle /media/nvme/llima/models/kokoro-sima \
  --wake-dir models/wake
```

The helper validates all supplied paths before updating `.env`; it does not
download voice assets or install their dependencies.

**USB audio.** Connect the M6 to Modalix and check its ALSA names:

```sh
arecord -l
aplay -l
```

Install `alsa-utils` if those commands are missing. Once ASR is configured, set
`NEATRIDE_DEVICE_AUDIO` and `NEATRIDE_DEVICE_OUTPUT` to the M6's stable ALSA name.
The example retains continuous capture and the 500 ms silence gate. Enable
**Hands-free · Hey SiMa** in the app after the readiness checks pass; barge-in is
optional in Sound & voice.

</details>

### Optional camera and media

For a USB camera, install GStreamer with V4L2, video conversion and TCP plugins.
Use `v4l2-ctl --list-devices` and `v4l2-ctl -d DEVICE --list-formats-ext` to confirm
its path and formats. The supplied sender expects **YUY2, 640 × 480, 30 fps**;
match `CAMERA_WIDTH` and `CAMERA_HEIGHT` in `.env`. Unsupported camera formats
require a matching sender pipeline. Model input resizing is handled separately.

For M6 music playback, copy `airport_lounge.mp3`, `night_life.mp3` and `happiness.mp3`
from the repository's `apk/app/src/main/res/raw/` into a DevKit directory and set
`NEATRIDE_DEVICE_MUSIC` to it. This needs PyGObject, GStreamer `playbin`, MP3 decoding
and `alsasink`. See the [music notices](https://github.com/SiMa-ai/demo-palette-ivi/blob/main/apk/THIRD_PARTY.md).
Without this configuration, music plays on the tablet.

The optional Samples picker requires a separately supplied image set and
`NEATRIDE_PARKING_SAMPLES`. Sample images are not bundled; use the live camera to
try the parking adapter without them.

## 3. Start and check

From the backend/runtime directory, run configured components in separate terminals:

```sh
# Kokoro, after completing its separate environment setup:
NEATRIDE_PYTHON=/media/nvme/llima/models/kokoro-sima/.venv/bin/python \
  bash scripts/start-speech.sh
```

```sh
bash scripts/start-camera.sh  # only when a camera is configured
```

```sh
NEATRIDE_PYTHON="$PWD/.venv/bin/python" bash scripts/start-demo.sh
```

Add `--check` to the last command to inspect resolved commands without loading
models. In another terminal:

```sh
curl -fsS http://127.0.0.1:9998/v1/models
curl -fsS http://127.0.0.1:5001/ready
curl -fsS http://127.0.0.1:5001/api/state
curl -fsS http://127.0.0.1:5001/v1/audio/voices
# When Kokoro is configured:
curl -fsS http://127.0.0.1:8089/api/health
```

| Feature | Check before use |
| --- | --- |
| Chat model | `/ready` returns `status: ready` |
| Voice input | `/ready` returns `asr_enabled: true` and `asr_ready: true` |
| M6 and speech | `/api/state` has `device_audio: true` and `tts_enabled: true`; Kokoro health returns `ready: true` and Bella appears in the voices list |
| Camera | Open Look around: the preview appears and `/api/state` shows `camera.connected: true` |

Capability flags confirm configuration, not physical microphone or speaker operation.
Complete the live sequence below. Logs are in `.runtime/`. Ctrl-C stops each
component; these foreground scripts do not configure automatic startup on boot.

| Port | Purpose | Access |
| --- | --- | --- |
| 5001 | Palette IVI API and diagnostic monitor | Tablet on trusted LAN |
| 9998 | Neat GenAIServer | Loopback |
| 8089 | Kokoro speech | Loopback |
| 6000 | Optional NV12 camera stream | Loopback |

The demo API has no authentication; keep it on a trusted LAN. Open
`http://DEVKIT_IP:5001` for the browser diagnostic monitor; the native Android app
is the main interface.

## 4. Check the complete demo

Connect the tablet using the [Android guide](https://github.com/SiMa-ai/demo-palette-ivi/blob/main/apk/README.md).
After voice setup, use Hey SiMa once, then continue after each reply:

1. “Set the driver temperature to 72 degrees.” Then “Make it one degree warmer.”
2. “Open the front windows.” Then “Close all the windows.”
3. “Show me the map.” Search for a nearby road destination and cancel the route.
4. “Look around.” Capture scene A, ask two follow-ups, then retake scene B.

Check the displayed state, M6 playback, reopened listening and scene replacement.
Test parking counts with known scenes; model answers are not ground truth.

## Development checks

```sh
python -m unittest discover -s tests -p 'test_*.py'
node tests/test_companion.js
```

These tests use fake inference endpoints; they do not replace DevKit validation.
