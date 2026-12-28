# KayaSTT Cactus ASR Integration

Status: integration investigation; runtime implementation is gated on validating the exact Hugging Face artifact and Cactus engine compatibility.

## Product requirements

- Optional backend named **KayaSTT** in Voice Studio; never change the fresh-install default.
- Hindi, Hinglish/code-switching, and English recognition.
- Download model weights from Hugging Face on demand; do not bundle weights in the APK.
- Run inference locally/offline after download.
- Keep the current Cloud, Kaya API, and locally trained Kaya backends intact.
- Do not silently fall back to another backend if KayaSTT is selected but unavailable.

## Verified repository metadata supplied for KAYROOT/KayaSTT

- License: Apache-2.0
- Task: automatic-speech-recognition
- Base model: Cactus-Compute/whistle
- Runtime tag: cactus-compute
- Languages/tags: Hindi, English, Hinglish, code-switching, Indian English, on-device, offline
- Datasets listed: IndicVoices, Vaani transcription, Shrutilipi, NPTEL, Kathbath, Rural Women ASR, Common Voice 17, LibriSpeech, FLEURS, MUCS-Hinglish

The reported MUCS-Hinglish score (35.21%) and 0 silent-clip hallucinations are user-provided benchmark claims; they must be reproduced with the model's own evaluation recipe before being presented as independently verified metrics.

## Runtime findings

Cactus documents an Android ARM64 native runtime and Kotlin/JNI bindings. Its Android path uses a native library and Kotlin bindings; transcription accepts a 16 kHz mono PCM16 byte buffer. The model is loaded from a local path and inference can then run offline.

Do not treat the repository as a Sherpa-ONNX or generic ONNX model. Do not add Sherpa model-loader assumptions.

## Implementation sequence

1. Read the Hugging Face repository file manifest and identify the exact runnable Cactus artifact (expected format must be confirmed; do not guess a filename), its immutable revision, size, and SHA-256.
2. Confirm the model archive's engine/runtime compatibility against a pinned Cactus Android runtime release.
3. Add a downloader that writes to app-private storage, verifies SHA-256, uses a temporary file + atomic rename, supports cancellation/retry/progress, and rejects unexpected size/hash.
4. Add a Cactus runtime adapter behind a small ASR interface. Initialize once per active session, serialize access to its native handle, and always destroy it on release.
5. Convert the live 16 kHz PCM16 utterance to the exact buffer format expected by Cactus. Preserve turn IDs and cancellation semantics; never block the main thread.
6. Add an explicit Voice Studio selection and model download/status UI. Selection remains optional and does not change the default.
7. Add tests for backend selection/migration, download integrity, corrupt/missing model, native init failure, silence/empty audio, cancellation, lifecycle release, and no silent fallback.
8. Verify Android Debug APK and unit tests in CI. Then validate WER/latency/RAM/battery and silence hallucinations on the target physical device.

## Hard gate before runtime code

The available Hugging Face metadata does not expose the repository's file manifest in the current integration. The exact model filename, immutable revision, and checksum are therefore not yet verified. No guessed URL, checksum, artifact name, or JNI API should be committed as if functional.
