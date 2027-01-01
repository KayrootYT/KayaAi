# Phase 6 — Task Planning & Multi-step Execution Audit

## Existing runtime
- `FeatureAiService.converseInternal` mission loop (up to 18 cycles / 240 s) reads a fresh `#N` screen snapshot each cycle and asks the existing provider for exactly one action tag, executing via `KayAiActionEngine.executeAll`.
- `KayaTaskTodoState` checklist (model-authored `TODO` tags, bounded 8 items), `KayaTaskRecovery` (max 3 retries → `STOP_AND_REPORT`), `KayaTaskSafety` (risk classification + explicit final-commit gate), `KayaFinalSafety.mustStop` (login/CAPTCHA/payment/place-order shield), `KayaTaskDirector` (deterministic food-order state machine).
- `KayaScreenTaskState` persists status/step/cancellation + redacted audit + Flow events.

## Phase 6 additions
- `core/KayaPlanGuard`: converts advisory checklist items into a bounded, structured `TaskPlan` with per-step action, expected observation, risk level and idempotency flag; validates step allowlist and capability preconditions before execution.
- **Idempotency / duplicate-send protection**: `KayaScreenTaskState.markCommitted(signature)` (bounded 12, persisted) prevents a consequential step (`SEND_SMS`, `SEND_WHATSAPP`, `CALL`, `SET_ALARM`, `REMINDER`, `CONFIRM_ACTION`, final commit) from executing twice inside one task due to a retry or replan.
- `DiagnosticsScreen` shows the structured plan, risk level and precondition issues alongside progress and redacted action history.
- 3 new unit tests cover plan building, validation and duplicate-commit blocking.

## Remaining manual acceptance
- Real-device "WhatsApp kholo aur Rahul ko message likho…" draft → read-back → explicit confirmation → send → verify flow (Phase 14); ambiguous-contact clarifying questions are provider-dependent.
