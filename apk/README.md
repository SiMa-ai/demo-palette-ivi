# NeatRide Android client

Native Kotlin / Jetpack Compose client for a simulated vehicle assistant running
on SiMa.ai Modalix. Vehicle controls are simulated; the app never controls a real car.
This is a source distribution, not an application currently shipped in Neat Apps.

## Requirements

- JDK 17, Android SDK Platform 35, Build Tools 35.0.0, and platform-tools.
- Android 9 (API 28) or newer; landscape tablet recommended.
- Internet access for the initial Gradle/dependency download.
- For inference: a separately configured NeatRide companion backend on Modalix.
  The APK does not include Gemma4, Whisper, Piper or Kokoro server models.

## Build and install

Open this directory in Android Studio and let it locate the SDK, or set
`JAVA_HOME` and `ANDROID_HOME` to your installed tools. From this directory:

```sh
./gradlew testDebugUnitTest assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `gradlew.bat`. On macOS/Linux, `bash scripts/build.sh` and
`bash scripts/install.sh` provide equivalent debug build/install helpers.
For multiple devices use `adb -s <serial> install -r ...`, or
`bash scripts/install.sh -s <serial>`.

The pinned Gradle wrapper is included. No project-local `.tools` directory or
files from the original developer's machine are required. The wrapper checksum
is pinned; dependencies and SDK versions are declared in the Gradle files.

Launch **NeatRide**, open **Settings → Connections**, enter your backend's URL,
and connect. There is no preconfigured devkit IP. A `.local` hostname works only
if your network resolves it; otherwise use the board's reachable IP address.
Existing installations retain their saved endpoint and preferences.

Without a backend you can inspect the simulated UI; voice/model inference needs
an available backend. Map tiles, place search and routing use external providers
unless you configure compatible endpoints in Settings → Maps.

## Release signing

A debug APK is installable and appropriate for evaluation. A release build is
optimized but **unsigned by default**, so it cannot be installed as-is.
To sign a release, set all four environment variables in your secure build shell:

- `NEATRIDE_KEYSTORE`: path to your keystore
- `NEATRIDE_STORE_PASSWORD`
- `NEATRIDE_KEY_ALIAS`
- `NEATRIDE_KEY_PASSWORD`

Then run `./gradlew assembleRelease`. The signed output is
`app/build/outputs/apk/release/app-release.apk`. Without signing credentials the
output is `app-release-unsigned.apk`. Never commit keys or passwords.

Keep your signing key: Android updates require the same application ID and
certificate. This app retains `ai.sima.codriver` for existing installations.
A differently signed APK cannot update the installed demo; do not uninstall it
unless you intend to discard its saved app data. This package does not include
an existing demo signing key.

## Inference and audio

Gemma4 interprets connected vehicle commands. The client validates the returned
command, applies simulated state changes, and includes a fresh state snapshot on
subsequent requests. Invalid commands and driving/access interlocks remain checked.

The backend advertises available speech, camera, parking and device-audio features.
With a supported USB microphone/speaker on Modalix, capture, wake detection,
Whisper, Gemma4 and speech playback run on the devkit. The tablet remains the UI.
Alternatively, tablet microphone capture/playback uses the backend speech API.
Local tablet wake/VAD models are optional features, separate from the devkit path.

Speech voices come from the backend catalog. Piper and Kokoro are not Android
system voices. Hands-free, interruption and follow-up behavior depend on backend
capabilities and configuration. Do not assume a particular devkit or model version
from the client build succeeding. Camera and parking need a compatible deployed
model/adapter and backend; no proprietary model download is included here.

## Tests and source

`./gradlew testDebugUnitTest` runs host JVM tests without a devkit or model download.
Hardware acceptance requires a configured devkit and is documented in the root release checklist.

- `app/src/main/java/ai/sima/companion/`: UI, API client, simulated vehicle and audio
- `app/src/main/res/`: layouts' artwork, fonts, icons and music
- `app/src/main/assets/`: notices and optional local wake/VAD assets
- `app/src/test/`: JVM tests
- `app/libs/`: pinned local speech runtime dependency
- `scripts/package-source.py`: allowlisted source archive with SHA-256 manifest

See [THIRD_PARTY.md](THIRD_PARTY.md) for asset notices and
[release gates](../RELEASE.md) for remaining Neat Apps integration work.
The app uses unauthenticated LAN HTTP for the current devkit API; use a trusted
network. Internet-facing deployment needs an authenticated service configuration.

## Troubleshooting

- **SDK/JDK not found:** configure Android Studio or set the tool paths above.
- **Install signature mismatch:** use the key that signed the installed app.
- **No devices:** enable USB debugging, accept the device prompt, and check `adb devices`.
- **Cannot connect:** verify the server URL, port, network reachability and `/ready` response.
- **No voice/camera:** check backend capability/model/device readiness; rebuilding the APK does not install server models.
