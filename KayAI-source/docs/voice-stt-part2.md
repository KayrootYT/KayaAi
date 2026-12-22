# KayAI voice engine — Part 2: offline STT model and inference

## Runtime

KayAI now uses the Apache-2.0 sherpa-onnx Android runtime (v1.13.5) as its ASR execution layer. The runtime supplies Android JNI/native inference and uses ONNX Runtime internally. The standalone ONNX Runtime dependency was replaced to avoid maintaining two separate inference integrations.

## On-device model catalog

Models are downloaded on demand from the public Hugging Face repository `parismitaglobalsolutions/indicconformer-sherpa-onnx` into app-private `filesDir/kayai_stt_models`. No model weights are bundled in the APK and no model download requires an account or API key.

| KayAI option | Model files | Approximate download | Use |
| --- | --- | ---: | --- |
| Hinglish Swift | Whisper-base int8 encoder/decoder + tokens | 150 MB | Hindi-English code-switching; Romanized Hinglish output |
| Hindi | AI4Bharat IndicConformer int8 + shared tokens | 190 MB | Hindi speech |
| English | NeMo FastConformer CTC int8 + English tokens | 170 MB | English speech |

The model family and usage paths follow the repository's Android sherpa-onnx instructions. The download manager checks HTTPS response codes, per-file size bounds, writes to temporary files, syncs and atomically renames completed files, and keeps downloads in private app storage. The native recognizer must also load the model before inference can succeed.

## Inference flow

1. User chooses a model in Live Voice.
2. User downloads it once; the model remains local for later offline use.
3. User grants microphone permission and starts a 16 kHz mono PCM16 capture.
4. On Stop, KayAI validates the WAV header and sample format.
5. sherpa-onnx creates an offline recognizer and stream, accepts normalized float samples, decodes locally, and returns transcript text.
6. Recognizer and stream native resources are released; the temporary recording is deleted.

Current implementation supports utterance-level transcription after Stop. It does not yet implement continuous streaming, VAD, wake-word, barge-in, or TTS. It is an actual model inference path, but it is not yet the complete conversational voice loop.

## Model licenses and attribution

The model repository declares Apache-2.0 for its package, while the README identifies component origins/licences:
- Hindi IndicConformer: AI4Bharat source model, MIT.
- English FastConformer: NVIDIA NeMo source model, CC-BY-4.0.
- Hinglish Swift: Oriserve Whisper-Hindi2Hinglish fine-tune, Apache-2.0.
- Runtime: k2-fsa sherpa-onnx, Apache-2.0.

Keep the model attribution visible in app documentation and any model distribution. Model weights are downloaded from the upstream repository and are not rehosted by KayAI.

## Important quality and device caveats

- Hinglish Swift is the smaller/faster variant (~150 MB), not the higher-capacity Apex (~1 GB). The upstream README reports materially different WER by benchmark; real-world accuracy must be measured on KayAI's own Hindi/Hinglish recordings.
- The catalog sizes are approximate. Users should download over Wi-Fi and keep sufficient free storage.
- The downloader enforces HTTPS, minimum/maximum file sizes, and atomic completion. Upstream currently does not publish per-file SHA-256 values in the README, so the final integrity gate is successful native model loading rather than a pinned cryptographic digest.
- No physical test has yet proven latency, RAM use, heat, battery use, or transcription quality on the target Android 16 / Dimensity 7300 device.
- Model download and inference are opt-in, user-triggered operations. Audio is not uploaded to a server.

## Verification required before merge

1. Confirm JitPack resolves sherpa-onnx v1.13.5 and Android ARM64 JNI packages.
2. Run debug/release compilation and all unit tests.
3. Download each selectable model and verify native recognizer initialization.
4. Record and transcribe representative Hindi, Hinglish and English speech on the target phone.
5. Measure cold-start latency, real-time factor, peak memory and thermal behavior.
