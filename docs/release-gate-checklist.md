# Phase 14 — Testing & Release Gate

## Automated (CI on every push)
- Kotlin/Java compilation (`compileDebugKotlin`, `compileDebugJavaWithJavac`)
- Full JVM unit test suite (router, task state Flow/audit, plan guard, idempotency, rate limiter, skill manifest, memory policy, wake-word gate, screen-capture policy, weather Open-Meteo/IMD parsing, provider capabilities, existing 300+ tests)
- Python backend API contract tests (existing CI job)
- Debug APK assemble + output verification + consistently named `KayaAi-apk` artifact
- Signing key: persistent `signing/kayai-debug.jks` (update-compatible debug builds)

## Manual device acceptance (not automatable in CI)
- Voice: Hindi / English / Hinglish multi-turn, silence/noise, barge-in ("bas", "ruko"), Bluetooth/headset, call interruption, permission denial.
- Wake word: false-positive / false-negative rate, battery impact, screen-off/OEM reliability (see `docs/wake-word-audit.md`).
- Screen Agent: TalkBack coexistence, font scaling, app/window changes, permission revocation, blocked sensitive apps.
- Screen capture: MediaProjection consent, secure windows, rotation, stop-on-cancel.
- End-to-end: app launch → draft message → read-back → explicit confirmation → send → verify; order flow up to final confirmation; weather UI on Light/Dark/AMOLED.
- Performance: battery, memory, CPU, network usage over a sustained session.

## Release gate status
- No known critical compile/test failure on `main` (CI green).
- No unconfirmed consequential action (typed allowlist + confirmation + idempotency + rate limit).
- No stuck microphone / screen-capture session (timeouts, cancel events, focus/call guards).
- All advertised UI controls are wired to real actions.
- Privacy disclosures in Settings and `docs/*-audit.md` match actual behavior.
- ⚠️ Real-device sign-off remains required before a production release.
