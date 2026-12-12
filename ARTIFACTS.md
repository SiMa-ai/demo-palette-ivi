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
It preserves an existing `.env`, model directories and runtime data. It does not
upgrade firmware or Neat, start services, or enable microphone/camera capture.

| Override | Purpose |
| --- | --- |
| `DEMO_IVI_HOME` | Choose a different runtime directory |
| `PYNEAT_PYTHON` | Select the SDK-compatible base interpreter |
| `NEATRIDE_PYTHON` | Select the application interpreter when starting scripts |

The installer prefers `$HOME/pyneat/bin/python` when no interpreter override is
supplied. Follow the installed README or [backend guide](backend/README.md) to
configure model paths and start the services.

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
