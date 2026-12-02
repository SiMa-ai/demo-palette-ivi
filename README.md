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

**You need:** a 32 GB Modalix with NVMe and compatible SDK 3.0 runtime, an Android
9+ tablet, an AIMIC-M6 USB speakerphone and an optional USB camera. Connect the
tablet and devkit to the same trusted network. Map search and routing require
access to your configured providers.

## Set up in four steps

| Step | What to do |
| --- | --- |
| **1 · Get the files** | Obtain matching Palette IVI backend and Android components. For this source draft, clone or download this repository and follow the build links below. Obtain compatible model artifacts separately from the [SiMa Model Browser](https://developer.sima.ai/models/). |
| **2 · Start Modalix** | Connect the M6 and camera, configure model/device paths, and follow [backend setup](backend/README.md). Check `http://DEVKIT_IP:5001/ready`; voice use also requires ASR and device audio to be ready. |
| **3 · Connect the tablet** | [Build and install the app](apk/README.md). In **Settings → Connections**, enter `http://DEVKIT_IP:5001`. In **Sound & voice**, choose Bella and enable **Hands-free · Hey SiMa** with devkit audio available. Configure map providers and the starting location. |
| **4 · Try a follow-up** | Say “Hey SiMa, set the driver temperature to 72 degrees.” After the reply, say “Make it one degree warmer.” Check for 73°F, M6 playback and reopened listening. |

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
