# Technical notes

## Context and commands

Gemma4 interprets natural requests using stable instructions, a compact snapshot
of navigation, pending choices, climate, windows and vehicle status, and bounded
conversation history. The client validates structured commands and simulated
interlocks before applying actions. Follow-ups receive current state, including
confirmed changes. Trip replacement and cancellation use confirmation.

## Speech and vision

Devkit continuous PCM capture avoids reopening the microphone between turns.
Dedicated wake detection activates idle sessions; VAD supports endpointing and
optional interruption. The reference speech path transcribes completed utterances;
it is not token-by-token streaming ASR. Short replies and clause-based Kokoro
playback reduce time to first audio. Exact-audio caching helps repeated replies,
but does not establish uncached response speed.

Camera questions use an explicit captured frame. Follow-ups can reuse that frame;
recapture replaces it. Image context is scoped to visual tasks. Parking adapter
outputs require validation against known examples.

## Reference measurements

These are historical measurements from the SDK guide, **not validation of a newly
trained adapter or the current draft**. Reference: Gemma4 E4B mixed INT8/INT4 on
32 GB Modalix with SDK 3.0, measured November 25, 2026.

| Backend measurement | Result |
| --- | --- |
| Median model TTFT | 0.419 s |
| Median backend first token | 0.601 s |
| Median complete backend reply | 1.072 s |
| Median generation rate | 17.25 tokens/s |
| Strict command matches | 44 / 50 |
| Follow-up chain turns passed | 12 / 12 |

The sequential 50-case suite used temperature 0 and no images. Speech models were
loaded but inactive during the suite. Warm prefix/cache behavior was included;
this was not a controlled cold-start or acoustic benchmark. Four substantive
command mismatches remained; two additional strict misses omitted explicit units.

A separate three-turn room recording measured speech-end to first audible reply
at approximately **5.9 s, 3.6 s and 3.7 s** (median 3.7 s). The two temperature
replies hit the TTS cache. Boundary uncertainty was approximately 0.1–0.2 s.
This is not a 2-second end-to-end result or a guarantee for other models.

Before showcasing a new deployment, test a fresh command, a relative follow-up,
an interlock and a visual question. Measure STT, model TTFT, action handling and
TTS separately; use acoustic recordings for speech-end-to-audible latency.
