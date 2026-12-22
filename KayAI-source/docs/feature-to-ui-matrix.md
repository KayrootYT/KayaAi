# KayAI feature-to-UI matrix — draft from archive evidence

This matrix converts the feature families found in the Maya APK archives into a KayAI product surface. It is a design/implementation contract, not a claim that these features already exist in KayAI. Each row must move to **implemented + tested** only after code, Settings, permissions, status UI and tests are present.

| Capability evidenced in archives | KayAI screen / entry point | Required Settings | Android access / permission | Backend need | Required verification |
|---|---|---|---|---|---|
| AI chat and conversation history | Chat; conversation drawer | Default model, response style, history retention | None for text-only chat | Provider adapter; optional account sync | Streaming, retry, offline state, delete/export history |
| Multiple model providers and routing | Settings → AI provider; Chat | Provider selection and BYOK key | Internet | Direct provider adapters; no hosted gateway | Provider catalog tests added; real key/timeout/rate-limit tests and device verification pending |
| Live voice conversation | Voice screen and mic action | Voice mode, language, output voice, interruption | Microphone; foreground service while active | Optional speech/model provider | Audio focus, lifecycle, stop, permission denial, Bluetooth |
| Speech recognition / STT | Voice screen | STT engine, language, local/cloud mode | Microphone | Optional STT adapter | Partial/final results, silence, cancellation, offline |
| Text-to-speech / voice personas | Voice screen | Voice, speed, pitch, persona | Audio output | Optional TTS provider | Audio routing, interruption, accessibility |
| Wake word / background listening | Voice settings, visibly enabled status | Wake word, sensitivity, schedule, battery mode | Microphone + foreground service, only after opt-in | Optional model/config download | Android 16 restrictions, thermal/battery, disable/revoke |
| VAD / echo cancellation / barge-in | Voice screen diagnostics | Sensitivity, AEC, interruption threshold | Microphone | None for local DSP | Noise, echo, speakerphone, Bluetooth, device matrix |
| Memory and semantic search | Memory screen; "remember" action | Memory on/off, scope, retention, review/delete | None for local-only | Optional encrypted sync/embedding service | User review, delete propagation, retrieval quality |
| Agentic tasks / subagents | Agents screen; task composer | Autonomy level, tool permissions, confirmation policy | Depends on selected tool | Task orchestration, queue and audit | Plan preview, idempotency, cancellation, retries |
| Tool registry / action approvals | Tools screen and approval sheet | Per-tool allow/deny and risk policy | Per tool | Tool execution APIs/connectors | No side effect without approval; replay protection |
| Browser and web research | Browser / Research screen | Search provider, safe browsing, history | Internet | Search adapters; optional hosted fetch | URL validation, redirect handling, source citations |
| Maps / places | Tools → Places | Maps provider and location mode | Location only for nearby/current position | Maps/places API | Not implemented |
| App launching and screen automation | Tools → Automation | Per-app allowlist, confirmation, timeout | Accessibility service only after explicit opt-in | Usually local; optional task planner | Window-change abort, target revalidation, cancel, audit |
| Notification assistant | Tools → Notifications | Per-app/category filters, local-only processing | Notification listener access | None by default; optional sync only by consent | OTP redaction, private content retention, revoke |
| App lock / face lock / biometric gate | Security screen | Lock mode, timeout, protected apps | Biometric/device credential; camera only if truly required | None | Fallback, lockout, lifecycle, secure window |
| Screen lock / touch guard | Security screen | Trigger, timeout, exclusions | Accessibility/overlay only if required | None | Accidental activation, emergency exit, revoke |
| Safety triggers / SOS / find phone | Safety screen | Trigger phrase, contacts, location sharing, test mode | Notifications, location/call/SMS only per enabled action | Optional notification delivery | False-positive controls, explicit send/call approval |
| Calls / phone state | Tools → Phone | Call features, allowlist, quiet hours | Phone/call permissions only if feature requires them | Telephony integration optional | Android restrictions, denied permission, no surprise calls |
| SMS / message automation / auto-reply | Tools → Messages | Per-contact/app rules, templates, schedule | SMS permission where legally/technically allowed; notification access for supported reply actions | Optional sync | Preview, recipient verification, no send without consent |
| Contacts | Tools → Contacts | Access scope and sync policy | Contacts permission | Optional sync | Least-privilege query, revoke, delete |
| Email | Tools → Email | Connected accounts, send approval | OAuth via browser; no broad device permission | OAuth/token vault and mail API | OAuth state/PKCE, token revoke, send confirmation |
| WhatsApp/social workflows | Tools → Social | App allowlist, per-action approval | Accessibility or supported share intents | No private API scraping | UI drift, no automated send without approval |
| Files / photos / documents | Files | Default folders, indexing, retention | System Photo Picker / SAF; avoid broad storage | Optional backup/sync | Large files, MIME validation, cancel, restore |
| Backup and restore | Backup screen | Schedule, encryption, included data | File picker; network only for remote backup | Optional object storage and account isolation | Integrity, restore test, delete/revoke |
| TapSend / NFC transfer | Tools → Nearby Share | NFC enablement and transfer confirmation | NFC hardware/permission; foreground data transfer | None for local peer transfer | Device support, interrupted transfer, integrity |
| Terminal integration | Tools → Terminal | Enabled state, allowed commands, working directory | No root by default; scoped storage only | None | Command allowlist, output limits, cancellation |
| Wallpaper service | Personalize → Wallpaper | Wallpaper source, schedule | Wallpaper service API; media picker | Optional image source | Rotation, battery, restore default |
| Reminders / alarms / scheduled tasks | Activity → Scheduled | Schedule, notification sound, quiet hours | Notifications; exact alarm only when justified | Optional push sync | Doze, reboot, timezone, duplicate prevention |
| Notification delivery / nudges | Activity centre | Categories, quiet hours | Notification permission | Optional push service | Android 13+ permission denial, channels |
| Telemetry / operations upload | Settings → Diagnostics | Opt-in diagnostics and data categories | Internet | Telemetry endpoint | PII redaction, opt-out, retention, no secrets |
| Connected services / OAuth | Settings → Connections | Per-connector scope, disconnect/revoke | Browser/OAuth | OAuth callback, encrypted token vault | PKCE/state, least scope, expiry, revoke |

## Proposed primary navigation

1. **Chat** — text conversation, model picker and attachments.
2. **Voice** — live voice, STT/TTS state, wake-word controls and diagnostics.
3. **Agents** — plans, approved tools, running tasks and task history.
4. **Tools** — browser/research, files, automation, phone, social, NFC, terminal and safety utilities.
5. **Activity** — all background tasks, reminders, transfers, progress, cancellation and errors.
6. **Settings** — models, voice, memory, permissions, connections, privacy, appearance, battery and diagnostics.

The exact visible Tools categories should be permission-aware and hide unsupported device features with a clear reason rather than displaying dead controls.

## Global acceptance gates

- A feature must have an actual screen/action and Settings entry if configurable.
- Permission state is read from Android at runtime; do not show a static "enabled" switch when OS access is revoked.
- Every background task has a durable task ID, current state, progress where measurable, cancellation and terminal result.
- No fake AI response, fake connection status, placeholder button or hardcoded success.
- No sensitive feature auto-enables after install, update or reboot.
- Every external side effect requires a preview and explicit user approval.
- Every row requires unit tests, integration tests where applicable, permission-denial tests and Android 16 device testing.

## Status

The current GitHub client contains only the first Compose shell. This matrix is the target map for the next implementation phases; all feature rows remain **not implemented** until verified in code and tests.


## Phone Actions v1 (2026-12-20)

- Added a drawer entry for **Phone Actions**. The screen enumerates launcher-visible installed apps and opens the selected app using its Android launch intent.
- Added direct links to Android Settings and KayAI app settings, plus HTTPS-only URL opening through the user's browser.
- This is an explicit, user-triggered intent bridge only. It does not read screen contents, use Accessibility, send messages, tap controls, or perform destructive actions. Those require separate opt-in, preview and confirmation workflows.
- Launcher app visibility is declared with a narrow queries intent filter. Build and Android 16 device verification are pending until CI completes.

## Verified implementation updates (2026-12-19)

- **AI provider routing:** initial direct BYOK adapters are implemented for Gemini and nine OpenAI-compatible providers. Keys are stored with the Android Keystore-backed secret store. Settings can make a real test request. Unit tests cover provider IDs and endpoint metadata. GitHub Actions run #62 passed for the provider/memory/rules code present at that commit; later commits require their own build verification.
- **Memory and assistant rules:** locally stored memories and saved assistant rules are added to the current user prompt as bounded context. This is local-only memory, not remote semantic memory or cross-device sync.
- **Markets:** the drawer's Markets screen now fetches live cryptocurrency quotes through CoinGecko's public API, in USD and INR, for BTC, ETH, SOL, BNB, XRP, ADA, DOGE, TRX, TON and LINK. It does not provide stock prices. Public API rate limits and availability apply; the market screen's own CI verification is pending.
- **Not yet a hosted backend:** no KayAI account service, OAuth token exchange, remote memory service, task queue, push service or connector backend has been deployed. Do not show those as connected.
- **Browser:** currently delegates opening a URL to Android's installed browser. Search/research with indexed results and citations is not implemented.
