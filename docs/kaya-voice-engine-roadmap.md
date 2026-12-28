# Kaya Voice Engine — implementation contract

## Product rule
Kaya live voice, tap-to-talk, and recording must share the same audio front end and model interfaces. A disabled or untrained model must produce a clear readiness error. No silent Android SpeechRecognizer, Android TextToSpeech, Gemini, or third-party model fallback is allowed in the production Kaya-owned path.

## Current repository audit (2026-12-24)
- Live session is centralized in `KayaSharedVoiceSession`, used by the in-app assistant and floating overlay.
- Live capture uses `KayAiLiveAudioVad`; echo cancellation is device/platform-effect dependent.
- Offline recognition uses a trained local CTC model through `KayaLiveRecognitionRouter`. It is not yet a robust production-grade temporal acoustic encoder.
- Optional cloud STT/TTS clients call Gemini directly from the Android app. These are third-party paths, not Kaya backend APIs.
- Offline speech output uses `KayaOwnTtsEngine` with a Kotlin formant synthesizer and optional trained prosody/profile data. This is not yet a neural TTS/vocoder and must not be described as human-quality.
- Recording/media decoding is handled separately from the live session; integration and codec coverage need device tests.
- Existing `JarvisScreen` is a legacy UI name. It must not be deleted until callers/navigation are migrated; it can be renamed after a reference audit.

## Target interfaces
1. `KayaAudioInput`: 16 kHz mono PCM16, bounded buffering, VAD, echo handling, lifecycle-safe cancellation.
2. `KayaAsrEngine`: streaming partials + final transcript, language hint, confidence, timestamps.
3. `KayaTtsEngine`: chunked PCM output, prosody/style, cancellation token and first-audio latency.
4. `KayaVoiceSession`: one state machine shared by tap-to-talk, continuous live voice, and overlay.
5. `KayaMediaTranscriber`: MediaExtractor/MediaCodec decode to the same PCM front end used by live capture.
6. `Kaya Voice API`: authenticated first-party endpoints; model readiness is explicit; no provider fallback.

## Required model work
- ASR: replace the prototype framewise classifier with a temporal encoder (convolutional subsampling + conformer/transformer or equivalent), CTC/RNNT decoder, Hindi/Hinglish tokenizer, language-aware text normalization, speaker-disjoint evaluation, noise/reverb augmentation, and word error rate reporting.
- TTS: replace formant-only speech with a trained acoustic model plus neural vocoder, speaker embedding, Hindi phoneme/G2P front end, prosody and chunked streaming. Voice cloning must require explicit consent and speaker verification.
- Training: dataset manifest, validated audio/transcript pairs, duplicate detection, speaker-wise train/validation/test split, reproducible checkpoints, model cards, checksums, and quality-gated activation.

## Release gates
- No third-party model downloader or silent system speech fallback in the Kaya-owned production path.
- Live and uploaded media share a single decoding/resampling contract.
- Barge-in stops playback and invalidates the previous response before accepting a new turn.
- Tests cover malformed WAV, short/empty audio, cancellation, upload limits, missing model, invalid auth, and API timeouts.
- Report WER/CER, first partial latency, final latency, first-audio latency, real-time factor, RAM, thermal and battery results on physical devices before claiming superiority.


## Phase 8 routing policy update (2026-12-28)

- Speech output is routed through Kaya Own TTS only; legacy Gemini, Sarvam, Kaya Server, and Android Phone Voice selections are migrated to `VALUE_OWN`.
- Voice Studio exposes only Kaya Own TTS as the selectable speech engine.
- AI-brain model providers remain separate and are not removed by this TTS policy.
- The current offline synthesizer is formant-based; a trained neural TTS model is still a separate outstanding requirement.
