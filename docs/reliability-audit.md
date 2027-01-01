# Phase 13 — Reliability & Recovery Audit

## Verified controls
- **Checkpoints, not private screen data**: `KayaScreenTaskState.persist()` stores task ID, creation time, status, step index/text, bounded redacted audit lines and committed action signatures in SharedPreferences — never raw screen frames, audio or transcripts.
- **Process-death recovery**: `restore()` reactivates only `Running` / `Paused` / `Confirmation required`; completed/stopped/failed tasks are cleared so no stuck card reappears.
- **No blind replay of non-idempotent actions**: `markCommitted()` persists signatures for consequential steps (send/call/order/alarm) and `KayAiActionEngine` blocks duplicates; paused tasks call `awaitIfPaused()` before each step.
- **Bounded execution**: `KayaAgentLoop.MAX_CYCLES = 18`, `MAX_TASK_MS = 4 min`, `FeatureAiService.MISSION_BUDGET_MS = 240 s`, `CONVERSE_TIMEOUT_MS = 260 s`, `KayaSharedVoiceSession.COMMAND_TIMEOUT_MS = 260 s`, `KayaTaskRecovery` max 3 retries, `KayaActionRateLimiter` 30 actions/min.
- **Error / state honesty**: `Complete`, `Needs attention`, `Confirmation required`, `Paused`, `Stopped`; spoken "ruko/bas/stop" cancels task state and releases capture.
- **Permission revocation**: live VAD/overlay errors call `failSession` with exact reason; `WakeWordService.reportErrorAndStop` stops the foreground service when the mic permission or model is unavailable.
- **Redacted diagnostics**: `KayaScreenTaskState.redact()` scrubs long numbers and secret keywords before audit/diagnostics display.

## Remaining manual checks (Phase 14)
- Fault-injection tests on device for process death mid-task, network loss mid-LLM call, revoked Accessibility/location permissions and TalkBack coexistence.
