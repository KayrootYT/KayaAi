# Phase 5 — Accessibility & Android Action Engine Audit

## Verified existing controls
- `KayAiAccessibilityService`: optional, user-enabled Android Accessibility service. `screenAgentBlockReason()` returns exact blocker (switch OFF, awareness OFF, active app undetected, sensitive app, blocklist).
- Semantic-first execution: `readScreenElements` builds numbered `#N` nodes excluding `isPassword` fields; `tapElement` resolves by bounds IoU + label, then `clickNodeOrParent` (semantic `ACTION_CLICK`/`ACTION_FOCUS`) before `dispatchTapGesture` (65 ms) fallback; `clickByText` ranks exact > prefix > contains > token overlap, preferring clickable nodes.
- Safe input: `typeText` rejects `looksSensitive` and `KayaTaskSafety.isSensitiveFieldLabel`; `pressEnter`, `scrollScreen`, `swipe`, `longPressAt`, `runGlobalAction` all invalidate `#N` handles after dispatch.
- Bounded execution: `KayaAgentLoop.MAX_CYCLES = 18`, `KayaTaskRecovery` max 3 retries then `STOP_AND_REPORT`, `KayaScreenTaskState.cancel` as global stop.
- Settings: iOS-style Screen Agent / Awareness switches, "Open Android Accessibility Settings" button, ON/OFF status dot, per-app blocklist, explicit data-use explanation.
- TalkBack is never disabled; gestures are used only when semantic actions are unavailable.

## Phase 5 hardening
- **Unexpected window-change abort**: `clickByText` re-checks `activeRoot().packageName` after tree traversal and before clicking; `tapElement` re-checks package before dispatch. If the app/window changed mid-scan, handles are invalidated and the action is aborted with a clear "Screen badal gayi" message.
- Settings copy now states explicitly: screen elements are read only during user-started tasks, no screen recording/storage, and the switch / Android Accessibility Settings provide immediate disable paths.

## Limitations / manual acceptance
- Third-party apps with custom WebView/canvas UI or CAPTCHA/security challenges remain outside automation (`KayaFinalSafety.mustStop`).
- TalkBack coexistence, OEM gesture timing and font-scaling tests are manual device checks (Phase 14).
