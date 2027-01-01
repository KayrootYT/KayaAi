# Kaya AI — SkyDive-style Android completion tracker

This tracker is evidence-based. A source file existing is not considered proof that a capability works end-to-end.

## Phase 1 — Local screen text recognition

Status: implementation added; CI verification pending.

- Added ML Kit Latin and Devanagari text recognizers.
- Added local OCR matching for visible UI labels in English and Hindi.
- The screen agent now tries local OCR before Gemini Vision for a text-labelled target.
- Screenshot text is processed on-device. It is not uploaded by the local OCR path.
- Gemini Vision remains an optional fallback for icon-only or canvas controls.
- Added unit tests for Hindi/English label matching and normalization.
- Sensitive-package blocking and existing final-action confirmation checks remain in the action path.

Acceptance:
- `:app:testDebugUnitTest` passes.
- `:app:assembleDebug` passes.
- On a physical Android 16 device, verify Hindi and English labels, screen rotation, display scaling, app switching, and that no tap occurs when the OCR target is ambiguous.

## Remaining implementation and verification work

1. **Voice platform integration:** evaluate Android VoiceInteractionService / RecognitionService role integration; preserve the current in-app and overlay voice paths. Add explicit user setup and fallback when the assistant role is unavailable.
2. **Voice reliability:** add call-state pause/resume, native echo cancellation and streaming/turn detection where device APIs permit; verify interruption and audio routing on speaker/Bluetooth.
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
- The correction is committed as `9cf31d2bb099cdfbd9c83cfe7fe1b6f8fcb2732d`.
- A fresh CI run for this correction is still required before Phase 1 can be marked green.


## Phase 2 — notification privacy correctness

- Corrected first-run onboarding copy: notification access records only app name, category, and timestamp. It does not read/store message bodies, OTPs, or images.
- Existing `NotificationEventStore` remains metadata-only and user-granted notification-listener access remains optional.
- Remaining notification work: opt-in, per-app/category controls; active notification interaction with explicit user intent; sensitive-content redaction if any future content preview is introduced; tests for removal, retention, and permission revocation.
- Next voice reliability work: monitor call/audio mode changes and pause/resume microphone capture safely; the current shared session only checks telephony state when starting a session, so ongoing call transitions are not yet verified.
