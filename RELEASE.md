# Release readiness

The backend and APK have a published package installation path. This checklist
tracks what is needed for a reproducible customer voice-and-vision demo.

## Available

- Backend and APK built from the same repository revision, with install instructions.
- [Stable E4B mixed INT8/INT4 model and parking adapter](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-a16w8-4),
  plus the [E4B source LoRA](https://huggingface.co/simaai/Gemma-4-E4B-it-parking-assist-LoRA).
- [E2B model and its matching adapter](https://huggingface.co/simaai/Gemma-4-E2B-it-parking-assist-a16w8-4)
  for the lower-performance 16 GB proof of concept.
- Pinned E4B, E2B, Whisper small 0.6.1 and Kokoro downloads, SDK baseline and configuration examples.
- Public wake/VAD download instructions and the matching Hey SiMa keyword file.
- Camera, map, voice-readiness and live acceptance checks in the component guides.

## Before a complete customer demo

- Validate the documented Whisper small option with the intended voices and commands.
  It is supplied for the lower-performance E2B POC; recognition limitations still apply.
  Configure `WHISPER_MODEL_PATH` after downloading the compiled artifact.
- Provision a clean 32 GB DevKit using the published E4B build and current APK.
  Verify natural commands, multi-turn voice, camera retakes and navigation together;
  compilation results and unit tests alone do not establish this.
- Run the E2B POC voice/vision acceptance sequence on the publicly available 16 GB
  DevKit and measure memory use; retain the stated quality tradeoff versus E4B.
- Confirm the first-party source license with IT/legal; none has been assigned.
  Preserve model and third-party asset notices and confirm distribution permissions.
- Confirm the customer signing identity and update policy before promoting test APKs.

Sample parking images are optional and not bundled. Private recordings, deployment
backups and signing material are excluded from the repository. Runtime inference
and vehicle actions are demonstrated on simulated car state, not a real vehicle.
