# Component artifact contract

The app name is Palette IVI. `backend` and `apk` are component identifiers beneath the
project name selected for distribution; no registry namespace is assumed.

## Backend

Working directory: `backend/`.

```sh
python -m pip install -r requirements.txt
python -m unittest discover -s tests -p 'test_*.py'
node tests/test_companion.js
```

From the repository root, package the tracked backend source:

```sh
python3 tools/package-artifact.py backend
```

The archive contains a top-level `backend/` directory plus `artifact.json` with
component, full source revision and SHA-256 file hashes. It excludes model weights,
local configuration, recordings, virtual environments and generated outputs.
Dependencies and SDK-compatible `pyneat` must be provisioned on the target as
specified in the backend README. This is a source payload, not an offline bundle.
The component installer should preserve user configuration across upgrades and must
not start microphone/camera capture without configured device paths.

## APK

Working directory: `apk/`. Requires JDK 17 and Android SDK 35.

```sh
./gradlew checkKotlinFormat testDebugUnitTest assembleRelease
```

Provide the four signing variables listed in the APK README through CI secrets.
Without them, Gradle produces an unsigned build for verification only. For an
installable component, put Android's `apksigner` on PATH and package the signed APK:

```sh
python3 tools/package-artifact.py apk --apk-file apk/app/build/outputs/apk/release/app-release.apk
```

The packager verifies the signature, then creates an archive containing
`NeatRide.apk` and the same revision/hash manifest format. Install through the
pipeline's Android delivery mechanism (for host-side testing: `adb install -r`).
Never package an unsigned APK as an installable artifact. Preserve the signing
identity across versions; Android versionCode must increase for releases.

## Pipeline responsibilities

- Build both components from one clean commit and pin them to that revision.
- Attach both outputs to the same branch/release selection in the distribution service.
- Provision backend dependencies, install locations, lifecycle and upgrade policy.
- Manage signing secrets and Android package/version policy.
- Resolve external model identifiers/checksums before release.
- Test the installed artifacts on Modalix and a tablet, including follow-ups.

Package output goes to ignored `dist/`. The packager refuses dirty tracked source
or untracked source files, so manifests cannot silently identify a different
revision from their payload. CI wiring and registry descriptors are intentionally
configured separately.
