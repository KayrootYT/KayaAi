# KayaSTT ASR Integration

Status: implementation target clarified using the upstream Udgam Labs Shruti Android integration guide. Runtime wiring still requires validating the exact KayaSTT model graph contract and pinned artifacts.

## Product requirements

- Optional backend named **KayaSTT** in Voice Studio; do not change the fresh-install default.
- Hindi, Hinglish/code-switching, and English recognition.
- Download model files from Hugging Face on demand; do not bundle model weights in the APK.
- Run inference locally/offline after download.
- Keep existing Cloud, Kaya API, and other local ASR backends intact.
- If KayaSTT is selected but unavailable, show an explicit error; never silently fall back.

## User-provided KayaSTT metadata

- License: Apache-2.0
- Task: automatic-speech-recognition
- Base model: `Cactus-Compute/whistle`
- Runtime tag: `cactus-compute`
- Language/tags: Hindi, English, Hinglish, code-switching, Indian English, on-device, offline
- Datasets listed: IndicVoices, Vaani transcription, Shrutilipi, NPTEL, Kathbath, Rural Women ASR, Common Voice 17, FLEURS, MUCS-Hinglish

The MUCS-Hinglish score of 35.21% and 0 silent-clip hallucinations are user-provided benchmark claims for their selected evaluation setup; do not present them as verified for a different export/runtime.

## Visible KayaSTT Hugging Face file listing

Screenshot supplied 2026-12-28; repository page reports total size **53.3 MB**:
- `cached_decode.onnx` — 32.2 MB
- `encode.onnx` — 19.6 MB
- `preprocess.onnx` — 912 kB
- `tokens.txt` — 110 kB
- `uncached_decode.onnx` — 419 kB
- `README.md` — 28 bytes
- `LICENCE` — 13.8 kB
- `.gitattributes` — 1.52 kB

## Upstream integration reference: udgamlabs/shruti

The upstream README explicitly distinguishes two deliverables built from Cactus Whistle:
1. A single `.cact` model file for Cactus/Needle, about 29.5 MB. The README documents C API calls such as `cactus_load`, `cactus_transcribe`, and `cactus_stream_transcribe_process`; it says to ship the .cact file in native Android/iOS apps and notes that an Android app built on this engine had not been run/tested.
2. An ONNX export for ONNX Runtime/browser and a separate sherpa-onnx Android pack with a sample app, about 53 MB. This is the path matching the size and split-ONNX shape of the user screenshot most closely.

Upstream's Android guidance is therefore **Sherpa-ONNX pack + Android sample**, not Cactus JNI for these four ONNX files. Do not use Cactus JNI to load ONNX graphs.

Important quality caveat from upstream: its ONNX exports did not match the reference engine on every evaluation set; Hindi is explicitly listed as having more errors on a set. The reported 35.21 MUCS-Hinglish score and zero silent-clip hallucinations belong to the reference evaluation in the upstream results table, not automatically to this 53 MB ONNX Android pack. Validate the KayaSTT export separately before making performance claims.

Upstream also states:
- Android uses the sherpa-onnx pack and sample app (53 MB).
- Sherpa pack language selection is automatic; it cannot force `en`.
- Split audio longer than 30 seconds with VAD for the sherpa pack.
- Digital silence returns no text in their pack tests.
- After the first model download, inference is offline.
- On the cited older phone, the 53 MB sherpa pack used about 190 MB and had a 3.4 s load plus about 2.4 s for a 10 s clip; this is upstream's measurement, not a guarantee for KayAI or the target phone.

Reference: https://github.com/udgamlabs/shruti (README sections “Add Shruti to your app”, “How good is it”, “In an app”).

## Implementation route

1. Treat the KayaSTT four-graph package as a candidate sherpa-onnx Android model pack, not a Cactus .cact artifact.
2. Inspect the upstream Android sample and its exact model config (model type, token file path, input sample rate, decoding settings, VAD/30s segmentation) and compare with KayaSTT graph metadata.
3. Pin the exact KayaSTT repository commit and retrieve per-file SHA-256 / LFS OIDs. Verify the four ONNX files and tokens before install.
4. Integrate a pinned sherpa-onnx Android runtime version compatible with the sample. Avoid generic guessed model configuration.
5. Add an app-private downloader for all required files with size/hash verification, temp files + atomic rename, progress, cancellation, and retry.
6. Add the verified runtime adapter behind the existing ASR interface. Initialize lazily, serialize recognizer access, and release resources on session end.
7. Convert live audio to the exact 16 kHz mono input expected by the sample; segment clips over 30 seconds with the existing VAD.
8. Add explicit Voice Studio selection and model download/status UI. Selection remains optional and never changes the default.
9. Preserve live session turn IDs, cancellation, interruption, and stale-callback protection.
10. Add tests for selection/migration, download integrity, corrupted/missing files, init/inference errors, silence/empty audio, segmentation, cancellation, lifecycle, and no silent fallback.
11. Verify Android unit tests and Debug APK in CI; then measure WER, latency, RAM, battery, and silent-clip false positives on the target device.

## Current status

The upstream repository now clarifies the intended Android route for the matching 53 MB ONNX pack: sherpa-onnx Android sample. Exact compatibility between KayaSTT's graphs and that sample's config is still not proven. The next coding step is to inspect the sample/config and compare graph metadata, then implement the concrete adapter and downloader.

## Implementation update — optional live backend

The app now has an opt-in `KAYA_STT` backend value, a Voice Studio choice, and an on-demand installer. The installer resolves the current Hub commit once, downloads all required files from that immutable revision, verifies Xet/LFS SHA-256 or Git blob SHA-1, and atomically installs into app-private storage. It does not package model weights in the APK.

The live session loads this model only when `KAYA_STT` is explicitly selected and a complete verified installation exists. Missing or invalid model files produce a visible error; there is no fallback to cloud or another local model. The recognizer is released when the session stops or fails.

Draft PR: https://github.com/KayrootYT/KayaAi/pull/11

Still unverified: live Hugging Face tree API response against this repo, actual 53.3 MB download on device, graph compatibility at runtime, and speech accuracy/latency/memory on target hardware.