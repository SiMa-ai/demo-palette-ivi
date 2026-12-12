# Palette IVI

A voice-controlled automotive demo for Android tablets, powered by **SiMa.ai
Modalix**. Navigate, adjust climate and windows, check vehicle status, and ask
about a camera view. All vehicle controls and movement are simulated.

![Palette IVI Drive screen](docs/images/navigation.png)

## Choose your setup

| DevKit | Models | Experience | Download |
| --- | --- | --- | --- |
| 32 GB | Gemma4 E4B · mixed INT8/INT4 | Recommended for better response quality and more consistent command interpretation. | [E4B + parking adapter](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-a16w8-4) |
| 16 GB | Gemma4 E2B + Whisper small | Lower-bandwidth option for the 16 GB DevKit, with lower response quality and less consistent command interpretation than E4B. | [E2B + parking adapter](https://huggingface.co/simaai/Gemma-4-E2B-it-parking-assist-a16w8-4) |

Both downloads are compiled with **stable LLiMa 0.6.1 / Model SDK 3.0.0** and include
their matching `parking_assist` adapters. No compilation or separate adapter
download is needed. E4B and E2B adapters are not interchangeable.

You need:

- Modalix with **Platform 3.0.0**, **Neat/LLiMa/PyNeat 0.6.1**, Python 3.11+ and writable NVMe storage.
- An Android 9+ tablet on the same trusted network.
- A Linux/macOS host with authenticated [SiMa CLI](https://developer.sima.ai/software/getting-started/neat-library/install-or-update) and `adb` to install the APK over USB.
- For voice, an AIMIC-M6 USB speakerphone connected to Modalix. A USB camera is optional. Default map services need internet access.

## Install and run

### 1. Install the backend — on Modalix

```sh
sima-cli neat install 'demo-ivi@main' --env production
cd "$HOME/.local/share/demo-ivi"
. .venv/bin/activate
python -m pip install huggingface_hub
```

The installer creates a private environment and preserves existing settings.
It does not start services. For SDK interpreter overrides, see [installation options](ARTIFACTS.md).

### 2. Download and select your model — on Modalix

**For the 32 GB DevKit:**

```sh
hf download simaai/Gemma-4-E4B-it-parking-assist-a16w8-4 \
  --revision 6fc23f44304cd469dd57b15c5a54c75ecc3a1923 \
  --local-dir /media/nvme/llima/models/gemma4-e4b-parking-assist
bash scripts/setup-models.sh \
  --model-path /media/nvme/llima/models/gemma4-e4b-parking-assist
```

<details>
<summary>For the 16 GB DevKit: use E2B instead</summary>

Run these commands in place of the E4B commands above:

```sh
hf download simaai/Gemma-4-E2B-it-parking-assist-a16w8-4 \
  --revision dc12fe0303f87829555b4b2168a9f61f358f2ef5 \
  --local-dir /media/nvme/llima/models/gemma4-e2b-parking-assist
bash scripts/setup-models.sh \
  --model-path /media/nvme/llima/models/gemma4-e2b-parking-assist
```

</details>

Setup validates the model configuration and saves its path in `.env`. Keep
`devkit/`, `elf_files/` and `npy_files/` together. The supplied `.env` selects
`NEATRIDE_ADAPTER=parking_assist`; check this value if reusing an older configuration.

### 3. Configure voice and camera — on Modalix

Follow [voice setup](backend/README.md#voice-setup) to download and configure
Whisper small, Kokoro Bella, Hey SiMa wake detection and USB audio. These components
run on Modalix. Whisper small has known recognition limitations; test it with
your demo commands.

For Look around, follow [USB camera setup](backend/README.md#optional-camera-and-media).
Start Kokoro and the optional camera in separate terminals as shown in the
[startup instructions](backend/README.md#3-start-and-check).

### 4. Start the demo — on Modalix

```sh
NEATRIDE_PYTHON="$HOME/.local/share/demo-ivi/.venv/bin/python" \
  bash "$HOME/.local/share/demo-ivi/scripts/start-demo.sh"
```

Check from another terminal:

```sh
curl -fsS http://127.0.0.1:5001/ready
```

Chat is ready when `status` is `ready`. Voice also requires `asr_ready: true`,
Kokoro and working USB audio. See [readiness checks](backend/README.md#3-start-and-check)
if a component is unavailable. These scripts run in the foreground; Ctrl-C stops them.

### 5. Install the tablet app — on your host

Enable USB debugging, connect the tablet and accept its authorization prompt:

```sh
adb devices
sima-cli neat install 'demo-ivi@main' --env production --type apk
```

In the app:

1. **Settings → Connections:** enter `http://DEVKIT_IP:5001` and connect.
2. **Sound & voice:** select Bella and enable **Hands-free · Hey SiMa**.
3. **Settings → Maps:** check the starting location and [map service URLs](apk/README.md#map-settings).

Use matching backend and APK versions. See [APK installation](ARTIFACTS.md#android-apk)
for signing and multiple-tablet options. No source build is required for installation.

## Try it

Say **“Hey SiMa”** once, then continue when listening reopens after each reply:

| Feature | Try saying |
| --- | --- |
| Climate | “Set the driver temperature to 72 degrees.” Then “Make it one degree warmer.” |
| Windows | “Open the front windows.” Then “Close all the windows.” |
| Status | “What needs my attention?” |
| Navigation | “Navigate to San Jose.” Then “I want to stop at a cafe.” |
| Camera | “Look around.” Capture a frame, then ask “What do you see?” |

Before demonstrating, run the [short acceptance sequence](backend/README.md#4-check-the-complete-demo).
Use known scenes to check parking counts; see [release readiness](RELEASE.md) for
remaining hardware validation.

## How it works

![Tablet and Modalix connection diagram](docs/images/architecture.png)

The tablet runs the interface. Modalix handles wake detection, speech recognition,
Gemma4 inference, camera input and Kokoro speech. Gemma4 interprets requests;
the backend validates actions and maintains conversation and simulated car state.
It uses Neat's `GenAIServer` endpoints, with a separate application backend from
GenAI Studio. This is an Android app, not an Android Automotive OS integration.

For source builds, use the [backend guide](backend/README.md) and [Android guide](apk/README.md#build-from-source).
See [technical notes](docs/technical-notes.md) for reference timings and
[third-party notices](apk/THIRD_PARTY.md) for bundled assets.
