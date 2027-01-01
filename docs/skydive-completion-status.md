# Kaya AI — SkyDive-style Android completion tracker

This tracker is evidence-based. A source file existing is not considered proof that a capability works end-to-end.

## Phase 1 — Local screen text recognition

Status: CI verified on branch; physical-device acceptance pending.

- Added ML Kit Latin and Devanagari text recognizers.
- Added local OCR matching for visible UI labels in English and Hindi.
- The screen agent now tries local OCR before Gemini Vision for a text-labelled target.
- Screenshot text is processed on-device. It is not uploaded by the local OCR path.
- Gemini Vision remains an optional fallback for icon-only or canvas controls.
- Added unit tests for Hindi/English label matching and normalization.
- CI #625 passed: backend contract tests, Android unit tests, debug APK build, APK verification and artifact upload.
- Sensitive-package blocking and existing final-action confirmation checks remain in the action path.

Acceptance:
- `:app:testDebugUnitTest` passes.
- `:app:assembleDebug` passes.
- On a physical Android 16 device, verify Hindi and English labels, screen rotation, display scaling, app switching, and that no tap occurs when the OCR target is ambiguous.

## Remaining implementation and verification work

1. **Voice platform integration:** evaluate Android VoiceInteractionService / RecognitionService role integration; preserve the current in-app and overlay voice paths. Add explicit user setup and fallback when the assistant role is unavailable.
2. **Voice reliability:** call/audio-mode monitoring and microphone pause/resume are implemented; CI #636 passed. Android API 31+ uses live AudioManager mode-change callbacks. API 28–30 currently get only an initial mode check, not live transition monitoring. Native echo cancellation and streaming/turn detection, plus speaker/Bluetooth routing, remain to be verified.
3. **Screen perception:** validate OCR coordinate mapping against real screenshot dimensions, cutouts, navigation bars, rotation and density; add confidence/ambiguity rejection and post-tap verification. Add icon detection fallback only with explicit cloud-vision opt-in.
4. **Notifications:** retain metadata-only default; add user-configured notification actions only after explicit notification access, per-app allowlist, redaction and confirmation rules.
5. **Memory:** add semantic retrieval only when a local or user-configured embedding model is available; preserve review, edit, export and deletion controls.
6. **Browser agent:** add bounded form interaction, page-state verification, download controls and confirmation before submit/purchase/post/share.
7. **Backend:** deploy and secure the optional Kaya Voice API, provision real model weights, health/status reporting and authentication. Until models are installed, the API must continue to report unavailable rather than fake inference.
8. **Task reliability:** verify process-death recovery, network failure, app/window changes, cancellation, idempotency and final-step confirmation.
9. **Device validation:** test Android 16 plus OEM battery restrictions, microphone foreground-service limits, MediaProjection consent, Accessibility opt-in, TalkBack and font scaling.

## Safety invariants

- No hidden screen capture or microphone use.
- Screen capture only during a user-approved task/session.
- Never inspect password, PIN, OTP or payment credential fields.
- Never auto-confirm sending, calling, paying, purchasing, deleting, booking or publishing.
- Re-read the current screen after a window change; never reuse stale element IDs.
- Do not replay consequential actions after a crash or timeout without checking whether they already committed.

## Definition of done

A phase is complete only when source changes, relevant unit tests, CI build, and the corresponding physical-device acceptance checks are recorded. CI success alone does not prove OEM/device runtime behavior.


## Phase 1 CI correction

- The first CI attempt ran 340 unit tests and exposed one failure in Devanagari punctuation/whitespace normalization.
- Corrected the local OCR normalizer to preserve Unicode combining marks (`\\p{M}`), which are required for complete Devanagari text handling.
- The corrected normalizer was included in the Phase 1 implementation and verified by CI #625.


## Phase 2 — notification privacy correctness

- CI #627 passed: backend contract tests, Android unit tests, debug APK build, APK verification and artifact upload.

- Corrected first-run onboarding copy: notification access records only app name, category, and timestamp. It does not read/store message bodies, OTPs, or images.
- Existing `NotificationEventStore` remains metadata-only and user-granted notification-listener access remains optional.
- Added a separate metadata-tracking opt-in, OFF by default, plus per-category and per-app disable controls in the Phone Agent notification activity panel. The listener drops events when tracking, category, or app is disabled. The OS Notification Access grant remains separately user-controlled.
- Extracted the metadata-recording gate into a pure policy and added unit tests proving global opt-in is mandatory and disabled app/category filters block collection. SharedPreferences persistence and Android permission-revocation behavior still need device/instrumented coverage.
- Remaining notification work: active notification interaction with explicit user intent; tests for toggle persistence, event removal/retention, and permission revocation. Notification bodies, OTPs, images and action payloads remain deliberately uncollected.
- Phase 3 voice change: `KayaCallAudioMonitor` observes audio mode changes on API 31+; shared voice session and wake-word service pause microphone capture during ringing/in-call/communication modes and resume when normal mode returns. CI #636 passed. Starting a new shared session while a call is already active is rejected with a retry-after-call message.
- Physical-device acceptance remains pending: incoming cellular call, active call, VoIP call, wake-word pause/resume, speaker/Bluetooth routing, and interruption behavior. CI success is not device-runtime proof.


## Phase 6 — notification reliability

Status: implementation and automated test coverage added; CI and physical-device validation pending.

- Notification recording now requires all four gates: explicit tracking opt-in, currently enabled Android Notification Access, enabled category, and enabled app.
- Revoking Notification Access blocks new event writes even if the in-app opt-in remains enabled. Existing metadata history is retained and can still be cleared by the user.
- The Phone Agent notification panel displays the live Notification Access state and explains that collection is paused after access is revoked. The master switch can always be turned OFF; enabling requires Notification Access.
- Preference writes for the opt-in and app/category filters now use synchronous commits so a completed UI action is durably stored before the UI reports the new state.
- Added Robolectric tests for preference persistence, permission revocation, metadata-only storage, clear behavior, seven-day expiry, and the 50-event cap.
- Notification payloads, message bodies, OTPs, images and action payloads remain uncollected.
- Still requires a physical Android 16 permission-revocation/re-grant test; automated Robolectric coverage does not prove OEM Settings behavior.


## Phase 6 — notification reliability

Status: implementation and automated test coverage added; CI and physical-device validation pending.

- Notification recording now requires all four gates: explicit tracking opt-in, currently enabled Android Notification Access, enabled category, and enabled app.
- Revoking Notification Access blocks new event writes even if the in-app opt-in remains enabled. Existing metadata history is retained and can still be cleared by the user.
- The Phone Agent notification panel displays the live Notification Access state and explains that collection is paused after access is revoked. The master switch can always be turned OFF; enabling requires Notification Access.
- Preference writes for the opt-in and app/category filters now use synchronous commits so a completed UI action is durably stored before the UI reports the new state.
- Added Robolectric tests for preference persistence, permission revocation, metadata-only storage, clear behavior, seven-day expiry, and the 50-event cap.
- Notification payloads, message bodies, OTPs, images and action payloads remain uncollected.
- Still requires a physical Android 16 permission-revocation/re-grant test; automated Robolectric coverage does not prove OEM Settings behavior.
