# KayaAI Phase 0 Audit & Phase 1 Core Control Plane

Baseline: `main` @ `f4da43e` · CI `53074194331` (313 unit tests, Python API contract tests, debug APK) passed.

## Architecture diagram → existing runtime mapping

| Diagram layer | Existing owner classes | Status |
|---|---|---|
| User Voice / Text → KayAI Android UI | `MainActivity`, `JarvisScreen`, `ChatScreen`, `MayaOverlayService`, `KayaBottomDock` | Implemented |
| Live Voice Engine | `KayaSharedVoiceSession`, `KayaVoiceSessionCore`, `KayAiLiveAudioVad`, `KayaOwnTtsEngine`, `KayaVoiceAmplitude`, `KayaLiveSessionState` | Implemented (two-way VAD + barge-in + TTS) |
| Interrupt Manager | `KayaAgentLoop.isInterruptCommand`, `KayaSharedVoiceSession.executeCommand`, `KayaScreenTaskState.cancel` | Implemented |
| Intent Router | `KayaSmartRouter`, `PhoneActionCommandRouter`, `KayaIntentRouter` (Phase 1) | Implemented |
| Task Planner | `KayAiAgentPlanner`, `KayaTaskTodoState`, `KayaTaskDirector` (deterministic food ordering), `FeatureAiService` mission loop | Implemented |
| Task Context & Memory | `MemoryStore`, `KayaActionMemoryStore`, `KayaScreenTaskState` (audit + Flow), `KayAiAgentRuntime.buildSystemContext` | Implemented |
| Safety & Permission Manager | `KayaTaskSafety`, `KayaFinalSafety`, `KayaScreenAgentPolicy`, `KayaCapabilityRegistry` (Phase 1) | Implemented |
| App Launcher & Deep Links | `PhoneActionDispatcher`, `PhoneActionCommandRouter`, `KayaInstalledAppsScanner` | Implemented |
| Accessibility Service | `KayAiAccessibilityService` (semantic tree, tap/type/scroll, privacy redaction, `screenAgentBlockReason`) | Implemented |
| Gesture & UI Action Engine | `KayAiActionEngine`, `KayaScreenCursor`, `KayaMacroRunner` | Implemented |
| MediaProjection Screen Capture | `KayaScreenCapture`, `KayaVisionClient` | Implemented (session-scoped, consent-based) |
| OCR / Vision Processor | `KayaVisionClient` (Gemini multimodal, optional BYOK) | Partial (cloud vision only; no local OCR dependency) |
| AI Brain / Cloud API | `FeatureAiService`, `GeminiClient`, `ProviderApiClient`, `KayaWeather` (keyless direct) | Implemented |
| Diagnostics & Action History | `ui/DiagnosticsScreen`, `KayaScreenTaskState.audit` (redacted), `KayaScreenAgentPolicy.history` | Implemented (Phase 1) |

## Phase 1 control plane additions
- `core/KayaIntentRouter` — deterministic intent classification + typed/validated command schema (allowlist, sensitive payload rejection).
- `core/KayaCapabilityRegistry` — single live view of on-device capabilities and permission status.
- `core/KayaAssistantCoordinator` — thin single entry point for interrupt/confirmation/audit; reuses existing executors (no duplicate brain/voice/router/memory).
- `ai/KayaScreenTaskState` — extended authoritative persisted task state: task ID, creation time, bounded redacted audit trail, `StateFlow<TaskStatus>` and `SharedFlow<TaskEvent>`.
- `ui/DiagnosticsScreen` — capability status, task state, Stop control and redacted action history.

## Phase 2 — two-way voice hardening
- `KayaAgentLoop.isStandaloneInterrupt` / `isInterruptCommand`: low-latency standalone barge-in words (`bas`, `बस`, `ruk`, `ruko`, `stop`, `thahar`, `hold on`) without misclassifying "bas batao …".
- `KayaOwnTtsEngine.requestFocus`: real `AudioFocusRequest` loss listener stops TTS immediately when a call/navigation/media app takes focus.
- `KayaSharedVoiceSession`: call-state guard prevents opening the microphone or speaking over an active phone call (at start and after THINKING).
- Existing `KayAiLiveAudioVad` + echo-gated `interruptForNewSpeech` + `onTtsFinished → startListening` provide the continuous IDLE → LISTENING → THINKING → SPEAKING → LISTENING loop.

## Known limitations / next phases
- Wake-word on-device detection accuracy and battery impact require real-device measurement (Phase 3).
- Local on-device OCR is not bundled; cloud vision requires a saved Gemini key (Phase 4).
- Third-party app UI automation depends on Accessibility tree quality and is bounded by OS restrictions; consequential commits still require explicit confirmation (Phases 5–6, 12).
- Instrumentation/real-device tests for TalkBack, MediaProjection secure windows and OEM voice restrictions remain manual (Phase 14).
