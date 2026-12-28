# Phase 4 — Autonomous Task Planner

## Execution contract

- Convert the user request into a dependency graph of specialist steps.
- Validate every graph before execution: unique step IDs, known dependencies, no self-dependencies, no duplicate dependencies, no cycles, and bounded task/step counts.
- Execute independent steps in the same topological layer concurrently; dependent steps wait for their prerequisites.
- Rebuild a remaining-work plan with `KayaTaskPlanPolicy.replan` after completed steps are acknowledged.
- Keep specialist failures visible in the final report rather than silently treating them as successful.

## Task history

Completed orchestrator runs are stored locally in SharedPreferences, capped at 30 records. The saved report contains a redacted task title, short summary, step counts, completion status, and timestamp. Email addresses, phone numbers, six-digit codes, and credential-like values are redacted. The Agent Dashboard exposes the latest 10 reports and a clear-history action.

## Safety boundaries

The planner only schedules existing specialist capabilities. Screen automation remains guarded by the app allowlist and sensitive-app policy. Banking/UPI actions do not submit payments; checkout, booking, login, and other external commitments still require explicit confirmation. No raw model prompts, credentials, or tool payloads are stored in task history.

## Verification

The phase is complete only after the repository CI workflow passes backend API tests, Android unit tests, Debug APK build, APK verification, and artifact upload for the latest Phase 4 commit.
