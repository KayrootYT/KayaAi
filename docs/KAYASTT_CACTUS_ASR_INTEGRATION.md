# KayaSTT ASR Integration

Status: repository file list has now been visually verified. Runtime compatibility is still under investigation; no inference implementation is claimed yet.

## Product requirements

- Optional backend named **KayaSTT** in Voice Studio; do not change the fresh-install default.
- Hindi, Hinglish/code-switching, and English recognition.
- Download model files from Hugging Face on demand; do not bundle weights in the APK.
- Run inference locally/offline after download.
- Keep existing Cloud, Kaya API, and other local ASR backends intact.
- If KayaSTT is selected but unavailable, show an explicit error; never silently fall back.

## Repository metadata

User-provided Hugging Face metadata for `KAYROOT/KayaSTT`:
- License: Apache-2.0
- Task: automatic-speech-recognition
- Base model: `Cactus-Compute/whistle`
- Runtime tag: `cactus-compute`
- Language/tags: Hindi, English, Hinglish, code-switching, Indian English, on-device, offline
- Datasets listed: IndicVoices, Vaani transcription, Shrutilipi, NPTEL, Kathbath, Rural Women ASR, Common Voice 17, FLEURS, MUCS-Hinglish

The MUCS-Hinglish score of 35.21% and 0 silent-clip hallucinations are user-reported benchmark claims. They must be checked against the model card/evaluation recipe before being presented as independently verified.

## Visible Hugging Face file listing (screenshot supplied 2026-12-28)

Repository page reports total size **53.3 MB** and shows:
- `cached_decode.onnx` — 32.2 MB
- `encode.onnx` — 19.6 MB
- `preprocess.onnx` — 912 kB
- `tokens.txt` — 110 kB
- `uncached_decode.onnx` — 419 kB
- `README.md` — 28 bytes
- `LICENCE` — 13.8 kB
- `.gitattributes` — 1.52 kB

This visible manifest establishes that the published model artifacts are split ONNX graphs plus a token file. It does **not** establish that the ONNX graphs are directly loadable by Cactus runtime, nor that they follow a specific Sherpa-ONNX model contract.

## Runtime compatibility gate

The model metadata names Cactus Whistle as its base/runtime family, while the visible files are split ONNX graphs. These are two separate facts and must not be conflated.

Before selecting an Android runtime:
1. Inspect ONNX graph metadata (IR/opset, input/output names, tensor types/shapes, external data references) for all four graphs.
2. Inspect the actual 28-byte README and repository commit history/model card for the intended inference pipeline and preprocessing contract.
3. Determine whether the model is an export supported by a documented Cactus Android API, a Moonshine-compatible ONNX package, or a custom pipeline.
4. Pin the exact repository commit and retrieve per-file SHA-256 / LFS OIDs from the Hugging Face API.
5. Run a reference inference using the model owner's intended runtime and compare output on Hindi, English, Hinglish, and silent audio.

Do not infer runtime compatibility from filenames alone. Do not add Cactus JNI or Sherpa loaders until the contract is verified. Cactus runtime documentation by itself does not prove that these ONNX files are Cactus-native model artifacts.

## Implementation plan after validation

1. Add an app-private downloader for the verified file set with pinned revision, size/hash verification, temp files + atomic rename, progress, cancellation, and retry.
2. Add the verified runtime adapter behind the existing ASR interface. Initialize lazily, serialize native/session access, and release resources on session end.
3. Convert the live capture audio to the exact sample rate/channel/sample format required by the model's verified preprocessing contract.
4. Add explicit Voice Studio selection and model download/status UI. Selection remains optional and never changes the default.
5. Preserve live session turn IDs, cancellation, interruption, and stale-callback protection.
6. Add tests for selection/migration, download integrity, corrupted/missing files, init/inference errors, silence/empty audio, cancellation, lifecycle, and no silent fallback.
7. Verify Android unit tests and Debug APK in CI; then measure WER, latency, RAM, battery, and silent-clip false positives on the target device.

## Current status

The file list is now known, but model graph contracts, immutable revision/checksums, and the intended inference runtime are not verified. Therefore the next correct action is artifact inspection/reference inference, not writing a speculative Android runtime integration.
