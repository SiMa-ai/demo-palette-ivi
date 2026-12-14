# Palette IVI packages

Palette IVI is distributed as two matching components: the Modalix backend and
Android APK. Models are downloaded separately. Start with the [setup guide](README.md).

## DevKit backend

On Modalix, with authenticated SiMa CLI and compatible Neat/PyNeat installed:

```sh
sima-cli neat install 'demo-ivi@main' --env production
```

The installer creates `$HOME/.local/share/demo-ivi`, installs the backend wheel
in a private `.venv` and copies the launch scripts, configuration and README.
It preserves existing device settings, model directories and runtime data, then
attempts model setup. It reuses a valid configured model or detects a single
deployment under `models/`. If none is available, installation completes with
instructions to configure one; multiple candidates require an explicit selection.
It does not upgrade firmware or Neat, start services, or enable microphone/camera capture.

| Override | Purpose |
| --- | --- |
| `DEMO_IVI_HOME` | Choose a different runtime directory |
| `PYNEAT_PYTHON` | Select the SDK-compatible base interpreter |
| `NEATRIDE_PYTHON` | Select the application interpreter when starting scripts |
| `DEMO_IVI_MODEL_PATH` | Configure an already downloaded chat model during installation |
| `DEMO_IVI_MODEL_ID` / `DEMO_IVI_MODEL_VARIANT` | Retrieve a selected Model Registry deployment during installation |

The installer prefers `$HOME/pyneat/bin/python` when no interpreter override is
supplied. Follow the installed README or [backend guide](backend/README.md) to
configure model paths and start the services.

After a pinned Hugging Face download, configure its local directory:

```sh
bash "$HOME/.local/share/demo-ivi/scripts/setup-models.sh" \
  --model-path /media/nvme/llima/models/gemma4-e4b-parking-assist
```

For the 16 GB lower-bandwidth option, use the E2B path. The helper also accepts existing `--asr-path`,
`--kokoro-bundle` and `--wake-dir` assets, validates them and updates `.env`
without changing unrelated settings. See [model and voice setup](backend/README.md#2-configure-models-and-devices).

For a compatible deployment listed in SiMa's Model Registry, installation can
retrieve it directly:

```sh
DEMO_IVI_MODEL_ID=MODEL_ID DEMO_IVI_MODEL_VARIANT=DEPLOYED_VARIANT \
  sima-cli neat install 'demo-ivi@main' --env production
```

`DEMO_IVI_MODEL_BRANCH` selects the catalog branch (default `main`). Without
registry selectors, the installer does not download models. Optional local voice
paths can be supplied through `DEMO_IVI_ASR_PATH`, `DEMO_IVI_KOKORO_BUNDLE` and
`DEMO_IVI_WAKE_DIR`. Voice dependencies and device configuration remain separate.

## Android APK

On a Linux or macOS host with Android platform-tools and a connected Android 9+
tablet with USB debugging authorized:

```sh
sima-cli neat install 'demo-ivi@main' --env production --type apk
```

The installer uses `adb install -r` to preserve application data. For multiple
tablets, set `ANDROID_SERIAL`. It does not launch the app or change the saved
DevKit address. Android requires the same signing identity for in-place updates;
an incompatible signature is reported without uninstalling the existing app.

Published packages are signed. Release signing is used when configured;
otherwise the package is a debug-signed test build with a stable signing key.
Unsigned APKs are rejected by the installer. No signing keys are included in
distributed files. See [Android installation and source builds](apk/README.md).

## Matching versions

The backend and APK from a package build share the same source revision. Use the
same package selector for both components. `@main` follows the latest successful
main build; install both components together when updating, and record the
reported package versions for a repeatable deployment.

`metadata.json` describes the backend; `metadata-apk.json` describes the APK.
Model revisions and SDK requirements are documented separately in the model card
and the [model options](README.md#model-options). An APK update does not update
DevKit models or Python environments.

## Source builds

Follow the [backend](backend/README.md) and [Android](apk/README.md#build-from-source)
instructions to build locally. First-party licensing and hardware acceptance are
tracked in [release readiness](RELEASE.md).
