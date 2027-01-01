# Phase 3 — Wake Word Audit & Honest Capabilities

## Runtime verification (before implementation)
`WakeWordService` is **not** a stub. It runs an Android foreground service (`TYPE_MICROPHONE`, visible notification, "Hey Kaya" indicator) and performs real on-device keyword spotting by continuously feeding `KayAiLiveAudioVad` PCM into the active ASR model (trained CTC / Sherpa / ONNX / Conformer / Whisper Tiny) and passing transcripts through `KayAiWakeWordGate` (phrase filter + cooldown). On activation it sets `WakeSignal.requested`, launches `MainActivity` → `JarvisScreen` and starts listening.

- Stop control: foreground notification Stop action + Settings → Voice & Assistant `Stop` button + `ACTION_STOP`.
- Failure handling: without an active verified model or mic permission, the service reports the exact reason and stops.
- Boot restore: `KayaBootReceiver` restores only when the user previously enabled it; on Android 14+ it shows a tap-to-start notification (Android restricts background mic starts).

## Model/licence/resource notes
- **Offline Whisper Tiny** (`KayaWhisperModelManager`, downloadable in Voice Studio): open-source Whisper weights, ~75 MB model, higher CPU/battery; suitable when no custom model is trained.
- **Trained on-device CTC / Sherpa / ONNX / Conformer models** (`KayaModelStore`): user-activated models stored locally, no cloud upload in these modes.
- **Cloud modes** (`Gemini` / Kaya Voice API): require a saved key and network; transcripts are sent to the chosen provider only when the user explicitly selects a cloud STT backend.
- No new dependency or bundled model was added in this phase; battery/CPU/FPR/FNR figures must be measured on the target device over a real session before making claims.

## Phase 3 additions
- `KayAiWakeWordGate.Sensitivity` (`Responsive` / `Balanced` / `Strict`) with per-mode cooldown (1.2 s / 2.5 s / 3.5 s) and stricter prefix requirement in `Strict` mode.
- `WakeWordService` reads saved sensitivity at creation; `SettingsAssistantSection` exposes an iOS-style segmented control + a `"Hey Kaya"` phrase test (gate-level, clearly described as a phrase test, not a microphone test).
- `WakeWordService.isActive` + corrected `KayaCapabilityRegistry.WAKE_WORD` status in Diagnostics (no longer derived from unrelated voice flags).
- Softened Settings copy: hands-free reliability is device/OEM/Android-version dependent; screen-off operation is **not** promised.

## Acceptance / limitations
- 4 new unit tests cover sensitivity, cooldown and unrelated speech.
- Real-device false-positive/false-negative, battery, screen-off and OEM compatibility measurements remain manual (Phase 14); use `Strict` mode in noisy environments.
