# NeatRide

A conversational automotive demo powered by SiMa.ai Modalix. The app remains
**NeatRide**; the repository contains two separately installable components.

| Component | Runs on | Source and build instructions |
| --- | --- | --- |
| `backend` | SDK 3.0 Modalix devkit | [Server setup](backend/README.md) |
| `apk` | Android tablet | [Android build and signing](apk/README.md) |

Both components must be built from the same Git revision. Model weights are
external and their exact versions/checksums will be supplied before the PR.
First-party licensing remains pending IT/legal confirmation.

## Artifact handoff

Vulcan pipeline configuration and organization integration are handled separately.
This commit defines component boundaries and local build/package entry points; it
does not claim that CLI installation or artifact publication is configured yet.
See [artifact contract](ARTIFACTS.md). The pipeline should use these same builds for
feature branches and releases, selecting the same signing policy for installable
APKs. No credentials belong in this repository.

## Scope and release checks

The backend includes model serving, command/context handling and optional device
speech/camera services. The APK includes the existing native UI and its assets.
Tablet-local wake components are still present in this baseline; removing them
and validating the Modalix-only speech path is a pending change, not a completed
optimization. See [release gates](RELEASE.md) before distribution.
