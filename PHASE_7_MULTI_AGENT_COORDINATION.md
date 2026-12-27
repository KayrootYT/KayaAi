# Phase 7 — Multi-Agent Coordination

## Increment 1: fail-closed dependency execution

- A step is eligible only when every declared prerequisite has a successful result.
- Missing prerequisite output is treated as failure, not as empty context.
- Failed prerequisites block dependent steps and the failure propagates through later layers.
- The final Voice step is blocked when any required result failed, preventing a misleading success narration.
- Blocked steps emit `StepFailed` and are counted as incomplete in task history.

## Verification

Unit tests cover successful prerequisites, failed prerequisites, missing results, stable failure markers, and transitive propagation to the final voice step.

## Increment 2: structured handoff trace

- Each dependency handoff event carries source step ID, target step ID, full payload character count, and a verification flag.
- The downstream worker continues receiving the complete prerequisite result map; the 90-character text is only the terminal's compact preview.
- The terminal now displays the step trace, payload size, and verified/unverified state.
- Legacy/free-roam handoff events remain source-compatible through default metadata values.

The terminal test verifies source/target IDs, payload length, and verified state.

## Increment 3: bounded safe retry

- A single retry is permitted only for the explicit read-only allowlist: Research, Device snapshot, Vision analysis, Memory lookup, and installed-app listing.
- Retry is exception-only, delayed briefly, and capped at two total attempts.
- Browser navigation, Banking app launch, Voice, Planner, and other side-effect-capable agents are not automatically retried.
- Cancellation is rethrown immediately and is never converted into a retry.
- A failed second attempt emits one final `StepFailed` event and a stable failure result.

Unit tests cover the retry allowlist, the two-attempt cap, excluded side-effect agents, and invalid attempt numbers.

## Remaining Phase 7 work

Shared structured handoff payloads, typed step outcomes, bounded retry/reassignment, cancellation propagation, and integration tests for parallel orchestration remain separate increments.
