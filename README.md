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

- A 32 GB Modalix DevKit with NVMe, an SDK 3.0-compatible eLxr runtime,
  installed Neat/pyneat bindings, Python 3.11+ and `sima-cli`.
- An Android 9+ tablet on the same trusted network as the DevKit.
- A Linux or macOS host with `sima-cli` and Android platform-tools (`adb`) for
  installing the APK over USB.
- For voice: an AIMIC-M6 USB speakerphone and configured speech/wake models.
  A USB camera is optional. Map search and routing need configured providers.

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
existing configuration and data. Installation does not start services.
If your SDK bindings use a different Python environment, set `PYNEAT_PYTHON`
to its Python executable when installing. See [package installation options](ARTIFACTS.md).

### 2. Configure models and start the backend

The installer reuses a configured chat model, or detects a single deployed model
already under the runtime's `models/` directory. Otherwise, run one setup command
with the model ID and deployed variant selected in the
[SiMa Model Browser](https://developer.sima.ai/models/):

```sh
bash "$HOME/.local/share/demo-ivi/scripts/setup-models.sh" \
  --model-id MODEL_ID --model-variant DEPLOYED_VARIANT
```

Setup downloads through `sima-cli`, checks the deployment files, and writes the
model path to `.env` automatically. To reuse a model elsewhere, replace the two
registry options with `--model-path /path/to/deployed-model`.
Model weights are not bundled with the application. Select a model/variant
validated for this demo's action protocol; no arbitrary model is selected by default.
See [model, speech and camera setup](backend/README.md#2-configure-models-and-devices)
for optional voice and camera configuration.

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

For voice or camera use, also start the configured speech and camera services
as described in the [backend guide](backend/README.md#3-start-and-check).
Voice requires ASR, wake detection and device audio to be ready.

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
replacing `DEVKIT_IP` with the Modalix address. Configure map providers and the
simulated starting location. For voice, choose Bella in **Sound & voice** and
enable **Hands-free · Hey SiMa** once DevKit audio is ready.

### 4. Try the demo

Say “Hey SiMa, set the driver temperature to 72 degrees.” After the reply, say
“Make it one degree warmer.” Check for 73°F, speakerphone playback and reopened
listening. You can explore the simulated interface before voice is configured.

**Model readiness:** the reference uses Gemma4 E4B mixed INT8/INT4 and Kokoro Bella.
Exact model/adapter identifiers and compatibility with the target runtime are still
being validated. Whisper small is deprecated; replacement STT selection is pending.
Do not assume an arbitrary model download implements the required action protocol.

## Show the experience

![Palette IVI Climate screen with seat and temperature controls](docs/images/climate.png)

| Experience | Try saying |
| --- | --- |
| Cabin comfort | “I’m cold.” Then “Make it one degree warmer.” |
| Vehicle controls | “Open the front windows.” Then “Close all the windows.” |
| Status | “What needs my attention?” |
| Navigation | “Navigate to San Jose.” Then “I want to stop at a cafe.” |
| Vision | “Look around.” Capture a frame, then ask “What do you see?” |

These are acceptance examples, not a claim that an unvalidated model passes every
request. Parking occupancy requires a compatible adapter and known test images.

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
reference measurements. Source licensing is pending IT/legal confirmation;
third-party asset notices are in [the Android component](apk/THIRD_PARTY.md).


## Development from source

For local development, follow the [backend source setup](backend/README.md)
and [Android build instructions](apk/README.md#build-from-source).
[Component packages](ARTIFACTS.md) documents metadata, installers and publication.
