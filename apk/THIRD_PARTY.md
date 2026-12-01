# Third-party materials

Preserve these notices when distributing source or APKs. Gradle dependency
coordinates/versions are in app/build.gradle.kts; retain their upstream notices.

## Music

- Airport Lounge — Kevin MacLeod (incompetech.com), CC BY 4.0.
  https://incompetech.com/music/royalty-free/index.html?isrc=USUAN1100806
  File: app/src/main/res/raw/airport_lounge.mp3
- Happiness — Scott Buckley, CC BY 4.0, www.scottbuckley.com.au.
  https://www.scottbuckley.com.au/library/happiness/
  File: app/src/main/res/raw/happiness.mp3
- Night Life — Holizna, Retro Wave collection, CC0.
  https://opengameart.org/content/retro-wave-collection
  File: app/src/main/res/raw/night_life.mp3

CC BY 4.0: https://creativecommons.org/licenses/by/4.0/
CC0: https://creativecommons.org/publicdomain/zero/1.0/
Existing app credits identify these as full, unmodified recordings. The package
manifest records file hashes; verify downloaded-file provenance before publication.

## Fonts and artwork

Michroma and TASA Orbiter: bundled OFL notices in app/src/main/assets/licenses/.
Generated vehicle/cabin artwork prompts are recorded in assets-provenance/.
Brand marks and generated artwork are not assigned an open-source license by this
cleanup; confirm the project's intended license and redistribution authorization.

## Optional local speech assets

app/libs/sherpa-onnx-2.0.1.aar and app/src/main/assets/wake/* are included for
reproducible compilation/runtime. Their hashes are in the source manifest.
Upstream runtime: https://github.com/k2-fsa/sherpa-onnx
VAD upstream: https://github.com/snakers4/silero-vad
Exact binary/model acquisition receipts and their applicable notices still need
verification before public release. A hash proves identity, not licensing.

The source archive is a review/build candidate until these provenance checks and
the first-party source license are completed; it is not a public-release approval.
