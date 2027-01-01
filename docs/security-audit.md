# Phase 12 — Security, Privacy & Safety Audit

## Controls verified in code
- **Least privilege / explicit consent**: microphone, location, contacts, camera, notifications, Accessibility and MediaProjection are requested only for the feature that needs them; Settings explains each permission and live status (Diagnostics).
- **No credential collection**: `KayAiAccessibilityService.readScreenElements` skips `isPassword`; `looksSensitive` / `KayaTaskSafety.isSensitiveFieldLabel` / `KayaMemoryPolicy` block OTPs, passwords, card numbers and screen dumps; `redact()` scrubs audit lines.
- **Consequential action confirmation**: `KayaTaskSafety`, `KayaFinalSafety.mustStop`, `KayaSkillSafety`/`KayaSkillConfirmationGate`, `PhoneConfirmationPolicy`, `KayaScreenTaskState.requireConfirmation` and Jarvis/overlay Approve controls.
- **No silent uploads**: audio/screenshots/transcripts are sent only to the user-selected voice/AI provider; cloud vision only on explicit screen-action tags. Weather is keyless Open-Meteo + IMD WFS, no precise location upload to unrelated services.
- **Session-scoped capture**: `KayaScreenCapture` gates on active task/consent, stops on completion/cancel, never persists frames.
- **Bounded loops & global stop**: `KayaAgentLoop` (18 cycles), `KayaTaskRecovery` (3 retries), `KayaSharedVoiceSession` interrupt, `KayaScreenTaskState.cancel` + spoken "ruko/bas/stop".
- **Secrets**: Keystore-backed `SecureSecretStore`, no hardcoded credentials.

## Phase 12 additions
- `core/KayaActionRateLimiter`: max 30 device actions per minute (sliding window), enforced in `KayAiActionEngine.executeAll` so a misbehaving provider cannot spam taps/clicks.
- Unit test for rate limiting and window recovery.
- **Strict confirmation replies**: generic acknowledgements (`ok`, `theek hai`), politeness (`please`) and conversational fillers (`ji`, `aage`, `chalo`) cannot approve a pending consequential screen action; only explicit affirmative/action replies pass. Regression tests cover these ambiguous replies.

## Remaining manual checks (Phase 14)
- Revoked-permission and service-shutdown injection on a real device, TalkBack coexistence, OEM background-mic restrictions.