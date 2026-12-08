# Modalix-only speech client

The Android client no longer includes local wake/VAD models, sherpa-onnx/ONNX
Runtime, microphone recording, or the microphone permission. Wake detection,
speech recognition, speech synthesis and assistant playback require the devkit's
device-audio service. The tablet continues to handle UI and simulated vehicle state.

Removed settings include experimental tablet wake/barge-in, tablet microphone
energy tests and tablet transcription previews. Devkit hands-free and interruption
controls remain capability-gated. Existing backend address and app identity are
preserved. Backend code and model selection were not changed by this cleanup.

## Verification (November 30, 2026)

- Release build, Kotlin formatting and 41 remaining JVM tests passed.
- Ten tests for the removed tablet wake, endpointing and WAV code were removed.
- APK inspection found no local wake assets, sherpa or ONNX libraries.
- Merged APK permissions contain no RECORD_AUDIO permission.
- Release APK decreased from about 209.1 MB to 77.9 MB (decimal units).
- The cleanup build was installed in place using the tablet's matching development
  key. The subsequent settings-copy refinement was built but its final installation
  was paused. Install the latest build before hardware acceptance; no customer
  release signature was used.
- Offline mic action explains that Modalix device audio is required. Sound & voice
  has no local wake controls. The saved backend address remains present.

The devkit was offline. Live wake, barge-in, follow-up listening, camera inference
and spoken responses still need hardware validation before release. Test those
against the validated model/runtime combination once the devkit is available.
