# Palette IVI

An Android-based infotainment demo powered by **SiMa.ai Modalix**. Use natural speech to
navigate, adjust cabin comfort, control windows and lights, check vehicle status,
and ask questions about a camera view. Vehicle controls and movement are simulated.

![Palette IVI Drive screen with map and simulated vehicle](docs/images/navigation.png)

## One tablet and one devkit

![Tablet and Modalix connection diagram](docs/images/architecture.png)

The Android tablet presents the interface. The Palette IVI backend on Modalix manages
conversation context, device audio and camera input. Neat's `GenAIServer` handles
Gemma4 and compatible speech-recognition models; Kokoro provides spoken responses.
This is a separate backend, not the GenAI Studio application backend.

The client uses standard Android and Jetpack Compose, not Android Automotive OS
(AAOS), and does not integrate with vehicle services or the Vehicle HAL.

**You need:**

- A **32 GB Modalix DevKit** with mounted, writable NVMe storage, **Platform 3.0.0**
  and **Neat/LLiMa/PyNeat 0.6.1** for the published E4B deployment.
  Python 3.11+ and authenticated [SiMa CLI](https://developer.sima.ai/software/getting-started/neat-library/install-or-update) are required. See the E2B proof of concept below for the 16 GB DevKit.
- An Android 9+ tablet on the same trusted network as the DevKit.
- A Linux or macOS host with `sima-cli` and Android platform-tools (`adb`) for
  installing the APK over USB.
- For voice: an AIMIC-M6 USB speakerphone and configured speech/wake models.
  A USB camera is optional. Map search and routing need configured providers.

## Model options

| DevKit target | Model | Demo experience | Download |
| --- | --- | --- | --- |
| 32 GB | Gemma4 E4B · mixed INT8/INT4 | Recommended for response quality and more consistent command interpretation. Includes `parking_assist`. | [Compiled model + adapter](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-a16w8-4) |
| 16 GB | Gemma4 E2B + Whisper small · POC | Lower-performance proof of concept for the publicly available 16 GB DevKit. Response quality and command interpretation are less consistent than E4B. | [Compiled model + E2B adapter](https://huggingface.co/simaai/Gemma-4-E2B-it-parking-assist-a16w8-4) |

Both compiled downloads include their matching adapters; no compilation or
separate adapter download is needed. The [E4B source LoRA](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-LoRA)
is available for recompilation. The E4B and E2B adapters are not interchangeable.

**Voice:** [Whisper small for Neat 0.6.1](https://huggingface.co/simaai/whisper-small-a16w8/tree/v0.6.1)
is the lower-footprint speech option for the E2B POC. [Kokoro](https://huggingface.co/florianvoss/kokoro-sima)
provides Bella's voice. Follow [voice setup](backend/README.md#voice-setup) for pinned
downloads, Hey SiMa detection and USB audio configuration.

## Install the demo

The published `main` package contains two components: the Modalix backend and
Android APK. Install the backend on the DevKit and the APK from your host;
normal installation does not require cloning or building this repository.
Both commands below follow the latest successful `main` build in production.

### 1. Install the DevKit backend

Run on the Modalix DevKit:

```sh
sima-cli neat install 'demo-ivi@main' --env production
```

The installer creates `$HOME/.local/share/demo-ivi` with a private Python
virtual environment, launch scripts and an initial `.env`. Updates preserve
existing device configuration and data. It reuses a valid configured chat model
or detects a single deployment under its `models/` directory. Otherwise, configure
one below. Installation does not start services.
If your SDK bindings use a different Python environment, set `PYNEAT_PYTHON`
to its Python executable when installing. See [package installation options](ARTIFACTS.md).

### 2. Configure models and start the backend

Choose the model for your DevKit. First prepare the download CLI:

```sh
cd "$HOME/.local/share/demo-ivi"
. .venv/bin/activate
python -m pip install huggingface_hub
```

For **32 GB**, download E4B (about 11.4 GB):

```sh
hf download simaai/Gemma-4-E4B-it-parking-assist-a16w8-4 \
  --revision 6fc23f44304cd469dd57b15c5a54c75ecc3a1923 \
  --local-dir /media/nvme/llima/models/gemma4-e4b-parking-assist
```

Configure the downloaded model:

```sh
bash scripts/setup-models.sh \
  --model-path /media/nvme/llima/models/gemma4-e4b-parking-assist
```

The helper checks the deployment configuration and writes its absolute path to
`.env`, preserving unrelated settings. The supplied example selects
`NEATRIDE_ADAPTER=parking_assist`; ensure that value is set when reusing an older
`.env`. Setup does not load the model or start services.

<details>
<summary>16 GB proof of concept: use E2B instead</summary>

Use the backend environment above to download E2B (about 6.83 GB); the E4B download
is not needed for this configuration:

```sh
hf download simaai/Gemma-4-E2B-it-parking-assist-a16w8-4 \
  --revision 9df435b33c21878c56d0a70af90080ddf1d71a7a \
  --local-dir /media/nvme/llima/models/gemma4-e2b-parking-assist
```

Select E2B using the same helper; keep `NEATRIDE_ADAPTER=parking_assist`:

```sh
bash scripts/setup-models.sh \
  --model-path /media/nvme/llima/models/gemma4-e2b-parking-assist
```

Complete the [Whisper small, Kokoro and Hey SiMa setup](backend/README.md#voice-setup)
before starting with ASR enabled. This is the lower-performance POC configuration.

</details>

Keep `devkit/`, `elf_files/` and `npy_files/` together. The source adapter's
`adapter_model.safetensors` is for compilation, not the runtime model path.
For [voice and camera](backend/README.md#2-configure-models-and-devices), complete
the additional setup before enabling those features.

Start the backend on the DevKit:

```sh
NEATRIDE_PYTHON="$HOME/.local/share/demo-ivi/.venv/bin/python" \
  bash "$HOME/.local/share/demo-ivi/scripts/start-demo.sh"
```

Check readiness from another DevKit terminal:

```sh
curl -fsS http://127.0.0.1:9998/v1/models
curl -fsS http://127.0.0.1:5001/ready
```

`status: ready` confirms the chat model is registered. Hands-free voice also
requires `asr_ready: true`, a running Kokoro service and configured USB audio/wake
models. See the [startup checks](backend/README.md#3-start-and-check).

### 3. Install and connect the tablet

Enable USB debugging on the tablet, connect it to your Linux/macOS host, and
accept the tablet's authorization prompt. Run on the host:

```sh
adb devices
sima-cli neat install 'demo-ivi@main' --env production --type apk
```

For multiple connected devices, set `ANDROID_SERIAL` to the desired tablet's
serial number. The installer checks Android compatibility and updates the app
without uninstalling it. The APK is signed; demo builds use a stable debug key
when release signing is not configured. Android requires the same signing key
for an in-place update. See [APK installation details](ARTIFACTS.md#android-apk).

Open the app's **Settings → Connections** and enter `http://DEVKIT_IP:5001`,
replacing `DEVKIT_IP` with the Modalix address. Check service URLs and the simulated
starting location in [map settings](apk/README.md#map-settings). For voice, choose Bella in **Sound & voice** and
enable **Hands-free · Hey SiMa** once DevKit audio is ready.

### 4. Try the demo

Explore the simulated vehicle and climate controls by touch. After voice setup,
say “Hey SiMa, set the driver temperature to 72 degrees,” then “Make it one degree
warmer.” Check for 73°F, speakerphone playback and reopened listening. See the
[short acceptance sequence](backend/README.md#4-check-the-complete-demo) before a demonstration.

The E2B configuration is for evaluation on the 16 GB DevKit, not equivalent E4B
performance. Whisper small also trades recognition quality for a smaller footprint.
Use the acceptance sequence to assess your voices and demo commands.

## Show the experience

![Palette IVI Climate screen with seat and temperature controls](docs/images/climate.png)

| Experience | Try saying |
| --- | --- |
| Cabin comfort | “I’m cold.” Then “Make it one degree warmer.” |
| Vehicle controls | “Open the front windows.” Then “Close all the windows.” |
| Status | “What needs my attention?” |
| Navigation | “Navigate to San Jose.” Then “I want to stop at a cafe.” |
| Vision | “Look around.” Capture a frame, then ask “What do you see?” |

Before demonstrating, validate these commands with your selected model. Use known
scenes to check parking counts with the matching adapter.

## How it works

```mermaid
flowchart LR
    Mic[USB microphone] --> Wake[Wake detection and VAD]
    Wake --> STT[Speech recognition]
    STT --> LLM[Gemma4 + compact car state]
    LLM --> App[Validated action and reply]
    App --> TTS[Kokoro speech]
    TTS --> Speaker[USB speaker]
    App --> Follow[Follow-up listening]
    Follow --> STT
```

Gemma4 interprets requests. Validation checks supported actions and simulated
vehicle interlocks. Compact current state, stable prompts and bounded history
support follow-ups without continually growing the prompt. Continuous microphone
capture and clause-based speech playback reduce avoidable handoff delays.

See the [technical notes](docs/technical-notes.md) for timing definitions and the
reference measurements. [Release readiness](RELEASE.md) tracks outstanding
requirements; [third-party notices](apk/THIRD_PARTY.md) cover bundled Android assets.


## Development from source

For local development, follow the [backend source setup](backend/README.md)
and [Android build instructions](apk/README.md#build-from-source).
[Component packages](ARTIFACTS.md) covers installation options and version matching.
