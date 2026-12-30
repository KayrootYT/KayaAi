# KayaAi Full-App Connectivity Audit

Date: 2026-12-30
Scope: `app/src/main/java/com/kayai/assistant/**` (127 Kotlin files, ~37.6k lines), `AndroidManifest.xml`, unit tests.

## Verified connected
- Manifest components ↔ source classes: every Activity/Service/Receiver (including `KayaAssistActivity`, `KayaBootReceiver`, `KayaTileService`, `KayaAskWidget`) exists and is registered.
- Main navigation: Home / Voice / Chat / Memory / Settings destinations and Home quick actions are wired.
- Voice Studio: all 10 tabs (overview, live, language, dataset, train, online-models, offline-models, models, personality, storage) are rendered from `VoiceStudioHub`.
- Voice pipeline: STT → `FeatureAiService.converse` → TTS; Chat, Voice, Overlay and Camera use the same conversation entry point.
- Screen Agent: READ_SCREEN numbered elements → TAP_ID / CLICK_TEXT / CLICK_DESCRIPTION / CLICK_POINT / TYPE_TEXT / SCROLL / GLOBAL_ACTION / PRESS_ENTER / VERIFY_TEXT / WAIT_FOR_TEXT / RUN_MACRO, with final-commit guard and sensitive-package blocking.
- Built-in macros: deterministic runner + AI fallback, progress + stop support.
- Settings, theme, overlay lifecycle, wake service boot restart, assist intent and quick settings/widget shortcuts are connected.

## Fixes applied in this audit
1. **Bounded recovery wired into the mission loop**
   - `KayaTaskRecovery` was test-only; now failed screen steps in `FeatureAiService`'s mission loop trigger bounded recovery: attempt 1 → SCROLL_DOWN guidance, attempt 2 → WAIT_AND_RECHECK guidance, attempt 3 → STOP_AND_REPORT and task ends as `Needs attention` with honest blocker reporting. Successful steps reset the counter.
2. **Task templates now surface real missing details**
   - `KayaTaskTemplates.instructions()` now includes the missing shopping/trip fields computed by `missingShopping()` / `missingTrip()` instead of static generic text only.
3. **Single source of truth for screen action types**
   - Added `KayAiActionEngine.SCREEN_ACTION_TYPES` + `isScreenActionType()`; removed the duplicated list in `FeatureAiService` and reused the shared set in `isAuthorizedByUser()`.
4. **Brain profile fields are now editable and connected**
   - `KayAiAgentRuntime.buildSystemContext()` reads `assistant_rules`, `character_profile`, `soul_profile`, `skills_profile` from `kayai_feature_data`, but no UI wrote them. Added a "Brain Profile" editor in Voice Studio → Personality that saves these four fields (Chat, Voice and Overlay all read them).
5. **Dead code removed**
   - Removed unused wrappers/helpers: `FeatureAiService.generateResponse`, `generateConversationResponse`, `generate`; `MainActivity.launchKnownApp`/`launchMusicApp`; `KayaSetupSupport.openVoiceFromShortcut`; `LocalSkills.importWithConflictChoice`/`deleteSkill`; `KayAiAccessibilityService.clickFirstYouTubeVideo`/`typeIntoTarget`; `KayaGeminiLiveSttSession.isTurnActive`/`cancelTurn`; `KayaVoiceApiClient.clearCredentials`; `KayaMediaAudioDecoder.decodeUriToWav`; `KayaVoiceFoundations.clearLegacyBackendPreference`/`activeModelInfo`; `KayaTextSanity.isPlausibleShort`.
   - Helpers used by unit tests or active flows were kept.
6. **Compiler warnings/deprecations cleaned**
   - `FeatureAiService` always-true condition; `KayaReviewStore` nullable string warnings.
   - `LinearProgressIndicator` lambda overload; `LocalLifecycleOwner` moved to lifecycle-compose; `OnBackPressedDispatcher` in browser activity; `unsafeCheckOpNoThrow` on API 29+; explicit suppressions for legacy telecom/geocoder/window-color APIs.
7. **Tests**
   - Added assertions for missing-detail template output and shared screen-action classification.

## Remaining / known gaps (not changed in this pass)
- Device-only runtime verification still pending (no emulator/device available): OEM background restrictions, overlay/accessibility cursor, MediaProjection, boot receiver, assist entry, third-party UI labels, actual voice reply playback.
- Vision screenshot image-space coordinate mapping is not implemented; `CAPTURE_AND_ANALYZE` analyzes text but does not map image coords back to screen taps.
- Full `VoiceInteractionService`/`RecognitionService` integration, call-state auto-pause, notification-listener actions, native AEC/turn detection/streaming TTS, and embedding-based memory search remain future work.
- Preference stores `kayai_voice_studio` and legacy voice keys still overlap by design for backward compatibility; consolidation would need a migration pass.

## User-supplied `KayAI-fixed(2).zip` fixes (merged on top of the audit)
The attached zip was based on `fae5026` plus six custom files. Its fixes were merged without overwriting the newer audit changes:
1. **Release signing** — `app/build.gradle.kts` no longer falls back to the public debug key for release builds when release signing env vars are absent.
2. **Android 14+ boot restore** — `KayaBootReceiver` posts a `WakeWordService.showTapToStart` notification instead of illegally launching a microphone foreground service from BOOT_COMPLETED background context.
3. **Wake-word accuracy** — `KayAiWakeWordGate` treats standalone Hindi/Marathi words `काय`/`कया` as ambiguous (prefix required: `हे काय`, `अरे काया`), and adds Devanagari prefixes `हे`, `ओके`, `अरे`.
4. **Mic ownership tracking** — `KayaSharedVoiceSession.isAnySessionOpen()` (atomic counter tied to active sessions) tells the wake service when the mic is busy.
5. **Wake service reliability** — `WakeWordService`: `ACTION_STOP` explicitly disables wake state while system `onDestroy` no longer flips `enabled` off; `startForeground` failures fall back to the tap-to-start notification; after a wake activation it waits until no live voice session holds the mic (polling every 2s, 8s grace) before resuming capture, includes Whisper mode in the restart modes, and posts a high-priority "Kaya ne suna" notification when overlay permission is missing.
6. **Tests** — added ambiguous-Hindi wake phrase coverage in `KayAiWakeWordGateTest`.
