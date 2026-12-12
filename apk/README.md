# Palette IVI Android app

The native tablet interface for Palette IVI: navigation, cabin comfort, vehicle
controls, status and camera views. All vehicle actions are simulated.

![Palette IVI Climate screen](../docs/images/climate.png)

## Install and connect

Install the published APK from a Linux or macOS host with authenticated `sima-cli`
and Android platform-tools. Use Android 9+ and authorize USB debugging:

```sh
adb devices
sima-cli neat install 'demo-ivi@main' --env production --type apk
```

For multiple connected tablets, set `ANDROID_SERIAL`. If you already have the
signed APK file, use `adb install -r /path/to/app-release.apk` instead. Do not
install an unsigned APK. A landscape tablet is recommended.

1. Start the [Modalix backend](../backend/README.md) and join the same network.
2. Open **Settings → Connections**, enter `http://DEVKIT_IP:5001`, and connect.
3. Open **Sound & voice**, select Bella and enable **Hands-free · Hey SiMa** when
   devkit audio is available. Optional devkit barge-in permits interruption during
   a conversation without repeating the wake phrase.
4. Configure map providers and the simulated starting location in Settings.

Say “Hey SiMa, set the driver temperature to 72 degrees.” After the reply, try
“Make it one degree warmer.” Speech processing uses the configured Modalix
backend and USB audio device. Server model weights are not included in the APK.

The simulated interface can be explored without a backend. Voice, camera inference
and assistant commands need the devkit; map providers also need connectivity.

## Map settings

In **Settings → Maps**, check the saved starting position and service URLs:

| Service | Default for light demo use |
| --- | --- |
| Place search | `https://photon.komoot.io/api/` |
| Road routing | `https://router.project-osrm.org` |

Map rendering uses OpenFreeMap. These internet services are separate from local
inference. `localhost` on the tablet means the tablet, not Modalix. Use reachable
HTTPS endpoints; a hosted or private provider is needed for reliable deployments.

## Build from source

Install **JDK 17**, **Android SDK Platform 35**, **Build Tools 35.0.0** and
platform-tools. Open this directory in Android Studio, or set `JAVA_HOME` and
`ANDROID_HOME`. From `apk/`:

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat`. The debug build is automatically signed for local
testing. Initial dependency downloads require Internet access.

### Signed release build

Set these environment variables using your own signing credentials:
`NEATRIDE_KEYSTORE`, `NEATRIDE_STORE_PASSWORD`, `NEATRIDE_KEY_ALIAS` and
`NEATRIDE_KEY_PASSWORD`. Then run:

```sh
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Without signing credentials, the output is `app-release-unsigned.apk`, which must
be signed before installation. Keep keys outside source control. Updates must use
the installed app's signing identity; do not uninstall to work around a mismatch
unless you intend to discard saved data. The application ID remains
`ai.sima.codriver` for upgrade compatibility; the displayed app name is Palette IVI.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| Tablet not listed | USB debugging, authorization prompt and `adb devices` |
| Cannot connect | Devkit address, network and port 5001 readiness |
| Voice unavailable | Backend ASR, USB audio, wake artifacts and speech service |
| Camera unavailable | USB device, capture service and compatible vision model |
| Map unavailable | Configured search, routing and tile provider connectivity |
| Update rejected | Application signing identity and version |

Read [third-party notices](THIRD_PARTY.md) before redistribution. The source license
is pending IT/legal confirmation. For architecture and reference measurements,
see [technical notes](../docs/technical-notes.md).
