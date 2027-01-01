# Phase 10 — Cloud, Offline & Providers Audit

## Existing runtime
- `FeatureAiService`, `GeminiClient`, `ProviderApiClient`: 10 BYOK providers with keys in Keystore-backed `SecureSecretStore`; no credentials in source, logs or crash reports.
- Keyless local-first features: weather (Open-Meteo + IMD, with stale cache fallback), phone actions (alarms/reminders/volume/torch), memory & skills, Screen Agent via Accessibility.
- Direct weather answers bypass cloud LLM entirely; no silent upload of audio/screenshots/transcripts (cloud vision only on explicit `VISION_TAP` / `CAPTURE_AND_ANALYZE`).

## Phase 10 additions
- `AiProvider` capability metadata: `supportsVision`, `supportsTools`, `supportsStreaming`, `costTier`, plus `compatibleFallbacks(failed, needVision)` so fallback only considers compatible providers.
- `core/KayaOfflineStatus`: real network validation + honest offline/needs-network capability list.
- `DiagnosticsScreen`: shows online/offline status, selected provider, key configured state, vision/tools/streaming support, and offline availability.
- 2 unit tests for capability-filtered fallback.

## Limitations
- Automatic retry to another configured provider on 429/5xx is not yet wired into `FeatureAiService.callProvider`; this metadata is the prerequisite and can be wired next.
- Streaming STT/TTS is handled by existing voice engine; provider streaming is metadata only until a streaming provider path is added.
