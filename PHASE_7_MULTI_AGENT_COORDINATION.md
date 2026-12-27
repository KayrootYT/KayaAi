# Phase 7 — Multi-Agent Coordination

## Scope and completion criteria

Phase 7 coordinates specialist agents as a dependency-aware system. Completion requires validated plans, fail-closed dependency gates, traceable handoffs, bounded local retry, per-worker time limits, structured cancellation, manual-meeting consistency, and automated regression coverage.

## Implemented

- Dependency DAG validation happens before execution; malformed, cyclic, duplicate, or oversized plans are rejected by the planner policy.
- A worker starts only when every prerequisite has a recorded successful result. Missing or failed prerequisites block the worker and propagate a stable failure result to downstream steps, including final Voice.
- Manual Meeting Room workers use the same fail-closed dependency rule. A failed prerequisite blocks Trainer, Manager, and Voice steps that depend on it.
- Handoff events carry source/target step IDs, full payload character count, and a verification flag. The terminal shows a short preview and trace metadata; workers retain access to the complete prerequisite result map.
- Independent workers run concurrently with structured coroutine cancellation. Parent cancellation and an uncaught worker failure cancel siblings; result order remains deterministic.
- Automatic retry is bounded to one retry for local read-only Device, Memory, and installed-app lookup agents. Remote/billable and side-effect-capable agents are never retried automatically. Cancellation is never retried.
- Every worker invocation is bounded by a 90-second timeout. A timed-out worker is recorded as failed, dependent steps are blocked, and normal parent cancellation still propagates.
- Agent Room terminal events expose start, completion, failure, handoff, and meeting lifecycle information.

## Verification

Unit tests cover dependency success/failure/missing-output propagation, stable failure markers, retry allowlist and attempt bounds, parallel result ordering, parent cancellation, sibling cancellation on worker failure, bounded worker timeout, empty execution layers, and structured handoff rendering.

## Operational boundary

CI verifies compilation and automated unit tests. Real device behavior for external app launches, voice playback, notification access, and phone permissions still requires physical-device testing. OCR/image-based screen understanding is not claimed by this phase.
