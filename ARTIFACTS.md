# Component artifact contract

The app name is Palette IVI. `backend` and `apk` are component identifiers beneath the
project name selected for distribution. CI publishes both components beneath
the registered Vulcan root `demo-ivi/`.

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

## CI (GitHub Actions)

`.github/workflows/ci.yml` runs on every branch push, `v*` tag, pull request and
manual dispatch. Same-repository PR events skip the jobs because their branch
push already runs CI; fork PRs still build and test without publishing.
It resolves one version per run with `tools/ci/compute-version.sh`:

- tag builds use the tag without a leading `v` (`v0.3.1` → `0.3.1`);
- branch builds use `<VERSION>+<branch>.<commit12>.<UTC YYYYMMDDHHMMSS>`, for example
  `0.1.0+feat-neatride-server-startup.04c64d2924c2.20261201081649`.

The base comes from the root `VERSION` file (keep `backend/pyproject.toml` in step;
CI fails if they differ). The backend wheel and the APK `versionName` both carry
the resolved string; pip normalizes `-` to `.` in the wheel filename. APK
`versionCode` is `100 + run number`.

Outputs are uploaded as `neatride-backend-<version>` (wheel) and
`neatride-apk-<version>` (APK; suffixed `-unsigned` unless the
`NEATRIDE_KEYSTORE_BASE64`, `NEATRIDE_STORE_PASSWORD`, `NEATRIDE_KEY_ALIAS` and
`NEATRIDE_KEY_PASSWORD` secrets are set).

After both builds and their required tests succeed, push and manual runs call
`sima-neat/.github/.github/workflows/vulcan-publish-artifacts.yml@main` in the
selected GitHub environment (`production` by default). Pull requests build and test
without publishing.
The shared workflow discovers the bucket, repository publisher role, KMS key,
CloudFront settings and namespace from the Terraform-managed environment
config. Push builds publish to production. Manual runs default to production and can explicitly select staging. The config-reader role ARN is selected in the workflow source, so
this cross-organization caller needs no Vulcan account variables.
Do not add `ARTIFACT_PUBLISHER_ROLE_ARN` or `VULCAN_ENV` overrides.

Vulcan must deploy the corresponding staging or production grant for the exact
case-sensitive repository
`SiMa-ai/demo-palette-ivi` and immutable OIDC subject
`repo:SiMa-ai@54818805/demo-palette-ivi@1473769585:environment:<staging|stg|production|prod>`.
The GitHub environment must match the selected staging or production target;
Actions policy must allow the shared `sima-neat/.github` workflow. There is no
dev publishing target.

The publisher downloads only `neatride-*-$VERSION` from the current run, requires
at least two files, and uploads to:

```text
s3://sima-neat-artifacts-<staging|production>/demo-ivi/<encoded-branch>/<commit12>/artifacts/
```

It generates a manifest, refreshes the branch index and verifies the uploaded
files through CloudFront. GitHub build artifacts remain available for 30 days,
including when publishing fails. APK reports are excluded from the publish
pattern. An unsigned APK is a verification build, not an installable release;
the public release gates in `RELEASE.md` still apply to customer distribution.

After publication succeeds, `update-latest` calls the shared
`vulcan-update-latest-artifacts.yml` workflow in the same environment. It verifies
`demo-ivi/<encoded-branch>/<commit12>/artifacts/manifest.json` exists, then writes
that 12-character commit SHA followed by a newline to
`demo-ivi/<encoded-branch>/latest.tag` with `Cache-Control: no-store`.
The marker identifies the commit folder, not the package version. Failed builds,
pull requests and failed publications do not update it.
