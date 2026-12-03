# demo-palette-ivi component packages

The application is named Palette IVI.

CI publishes the DevKit backend and Android APK in one versioned Vulcan package,
under the registered `demo-ivi` namespace. Files are directly in the commit
folder, with no `artifacts/` subdirectory:

```text
demo-ivi/<encoded-branch>/<commit12>/
  metadata.json
  metadata-apk.json
  install-backend.sh
  install-apk.sh
  demo-ivi-backend-support.tar.gz
  <backend>.whl
  <tablet>.apk
  manifest.json
demo-ivi/<encoded-branch>/latest.tag
demo-ivi/branches.json
```

Both metadata variants use the sima-cli package schema, relative resource paths,
and SHA-256 checksums for every selected resource. They carry the same version
and full source revision. `metadata.json` selects only the backend wheel,
installer and support archive; `metadata-apk.json` selects only the APK and its
installer. Model weights, recordings and private configuration are not bundled.

## DevKit backend

Run on a Modalix DevKit with an eLxr SDK-compatible runtime, Python 3.11+ and
installed `pyneat` bindings:

```sh
sima-cli neat install 'demo-ivi@main' --env production
```

The installer creates a virtual environment with access to the SDK's existing
Python packages and installs the exact downloaded wheel and its dependencies.
It selects `$HOME/pyneat/bin/python` when available; `PYNEAT_PYTHON` or
`NEATRIDE_PYTHON` can explicitly select the compatible base interpreter.

Runtime files go to `$HOME/.local/share/demo-ivi`, overridable with
`DEMO_IVI_HOME`. The support archive provides launch scripts, configuration
examples and optional wake dependencies. sima-cli extracts it to
`demo-ivi-backend-support/` before invoking `install-backend.sh`.
The installer preserves an existing `.env`, model directories and runtime data.
It does not start services or microphone/camera capture.

To download a selected chat deployment during installation, set its registry
identifiers on the same command:

```sh
DEMO_IVI_MODEL_ID=MODEL_ID DEMO_IVI_MODEL_VARIANT=DEPLOYED_VARIANT \
  sima-cli neat install 'demo-ivi@main' --env production
```

`DEMO_IVI_MODEL_BRANCH` selects the model catalog branch (default `main`). To reuse
local assets instead, set `DEMO_IVI_MODEL_PATH`, with optional
`DEMO_IVI_ASR_PATH`, `DEMO_IVI_KOKORO_BUNDLE`, and `DEMO_IVI_WAKE_DIR`.
Without selectors, installation reuses a valid configured chat model or detects
one under the runtime's `models/` directory. If none is available, the backend is
installed and prints the model setup command; it is not ready to serve inference.
Multiple detected models require an explicit selection.

The setup helper validates deployment files and writes model paths to `.env`
without changing device settings. The same helper can be run after installation:

```sh
bash "$HOME/.local/share/demo-ivi/scripts/setup-models.sh" \
  --model-id MODEL_ID --model-variant DEPLOYED_VARIANT
```

Select a compatible model/variant from the Model Browser. Model retrieval uses
`sima-cli` and does not silently select an unvalidated default. A failed download
or invalid model stops setup before configuration changes. Existing services are
not stopped or started by setup. Configure device names if needed, and
then start the backend manually:

```sh
NEATRIDE_PYTHON="$HOME/.local/share/demo-ivi/.venv/bin/python" \
  bash "$HOME/.local/share/demo-ivi/scripts/start-demo.sh"
```

See [backend setup](backend/README.md) for model, speech and camera prerequisites.
Model and installed-device acceptance tests remain necessary before a demo.

## Android APK

Run the APK variant on a Linux or macOS host with Android platform-tools and an
Android 9+ tablet connected with USB debugging authorized:

```sh
sima-cli neat install 'demo-ivi@main' --type apk --env production
```

The installer selects the single authorized tablet. For multiple connected
Android devices, set `ANDROID_SERIAL` explicitly. It checks the selected
Android API level, then uses `adb install -r`, preserving application data and
letting Android enforce the existing signing identity. It does not uninstall
an existing application, launch it, or change its backend address.

CI produces a release-signed APK when all four release-signing secrets are
configured. Otherwise it publishes a debug-signed test APK. The debug key is
stored in the repository's `NEATRIDE_DEBUG_KEYSTORE_BASE64` Actions secret and
reused across builds and branches, so test updates retain the same signing
identity. Fork PR verification uses an ephemeral key and does not publish.
CI verifies the APK signature before generating metadata. `metadata-apk.json`
records whether the package uses debug or release signing.

A debug-signed APK can also be opened directly on the tablet after allowing
installation from the download source. A later release using a different key
cannot replace it in place; the installer reports Android's signature error
and does not uninstall the app or discard saved data. No signing key is
embedded in published packages or source. The standalone package generator
also identifies unsigned APKs and emits an installer that refuses them.
See [Android setup](apk/README.md) and [public release gates](RELEASE.md).

## CI and publication

Pushes run one build and publish to production after all required tests pass.
Manual dispatch defaults to production and can explicitly select staging.
Same-repository PR events skip the jobs because their push already runs CI;
fork PRs build and test without publishing.

`VERSION` supplies the base version and must match `backend/pyproject.toml`.
Tags use the version without the leading `v`; branches append their name,
commit and UTC build timestamp. Wheel and APK versions come from the same run.
The backend tests run on Python 3.11, 3.12 and 3.13. CI generates each component's
metadata and installer alongside its build output before uploading the GitHub
artifact. APK reports are excluded from the publishing pattern.

The shared `sima-neat/.github` workflows read the Terraform-managed environment
config and select the case-sensitive `SiMa-ai/demo-palette-ivi` publisher role
and `demo-ivi` namespace. The config-reader role is selected in workflow source;
no repository-specific account, publisher role or bucket variables are needed.
The staging and production grants are deployed; there is no dev target.

Publication writes the root manifest and branch index and verifies artifact
delivery through CloudFront. Only after publication succeeds does the shared
latest-tag workflow verify `<commit12>/manifest.json` and write the commit SHA
plus a newline to `latest.tag`, with `Cache-Control: no-store`. Failed builds
and publications do not update the marker. GitHub build artifacts remain
available for 30 days.

The older `tools/package-artifact.py` remains available for source archives from
a clean committed checkout; it is independent of these sima-cli CI packages.
