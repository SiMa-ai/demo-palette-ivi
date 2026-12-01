# Public release gates

This source tree is a review candidate. Do not publish it until these gates are closed.

- IT/legal confirms the first-party source license. No license is assigned by this cleanup.
- Confirm redistribution of SiMa branding and generated artwork.
- Verify exact acquisition receipts and licenses for the bundled sherpa-onnx AAR,
  local wake models and Silero model. Preserve upstream notices.
- Verify bundled music bytes against the sources in apk/THIRD_PARTY.md.
- Select and validate the replacement STT model; Whisper small is deprecated for
  insufficient recognition quality and performance. Validate latency and follow-up capture.
- Publish exact compatible Gemma4 mixed-INT8, parking adapter, Whisper, Kokoro and
  wake artifact identifiers/checksums. Generic family names do not define a reproducible release.
- Provision a clean SDK 3.0 devkit from the documented workflow and run voice,
  navigation, camera and consecutive-turn acceptance tests with the built APK.
- Select repository ownership, signing/release procedure and protected-branch policy.

Models, deployment snapshots, customer recordings and signing material are deliberately
outside this source tree. Private development backups are not part of this repository.

- Remove tablet-local wake inference and validate the Modalix-only audio path before release.
