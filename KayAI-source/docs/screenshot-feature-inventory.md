# KayAI screenshot-driven feature inventory

Source: `kayAI_ui_screenshots.pdf`, 22 pages. This is a clean-room product inventory based on the visible screens. It is not evidence that the reference app's backend is available or that every pictured feature is currently functional.

## Implementation rules

- Every user-facing capability must have a discoverable screen/action.
- Every configurable capability must have a Settings entry and persisted state.
- Every async/background operation must expose progress, completion, cancellation where safe, and recoverable errors.
- Never show a success state for an unimplemented integration.
- Request Android permissions only when the user invokes the relevant feature; show why, current status, and a route to system settings.
- Store API credentials locally using Android Keystore-backed encryption. Never log, sync, export, or include secrets in backups by default.
- External integrations must be opt-in, least-privilege, disconnectable, and have credential deletion.
- Safety-critical actions require explicit confirmation and an audit trail. Accessibility automation must be user-started, scoped, and revalidate targets before actions.
- Do not copy Maya branding, source code, assets, models, voice recordings, or proprietary workflows. Build independent KayAI implementations.

## Screen-by-screen inventory

| PDF page | Screen | Required capabilities |
|---|---|---|
| 1 | Welcome / orb | Intro, animated assistant identity, voice guidance toggle, onboarding pagination, skip |
| 2 | Provider key onboarding | Gemini API key instructions, external AI Studio link, paste, save, encrypted storage, skip, validation |
| 3 | Core permissions | Microphone, notifications, camera, calls, contacts, SMS, location, media/files, call-state, Bluetooth; explain and request individually |
| 4 | Advanced permissions | Battery optimization guidance, overlay permission, notification listener, accessibility service, default assistant role, status/recovery |
| 5 | Home | Assistant orb/state, energy/status indicator, music, reading, journal, weather, date, mood, prompt composer, attachment, send, bottom navigation |
| 6 | Navigation drawer | Search settings, Home, assistant home, markets, marketing, documents, photos, website/coding, terminal, games, browser, accessibility, settings, rules, PC-phone, privacy, about, upgrade, notifications |
| 7 | Memories | User profile/memory, learned tasks, run task, auto-save toggle, backup and restore |
| 8 | Chat | Persistent chat, text, image/PDF/Markdown attachments, send, message states, errors and cancellation |
| 9 | Personal settings | Name, voice/persona choice, optional phone number, music provider/favourite song, Gemini key save/test, YouTube channel/API key |
| 10 | Assistant settings | Assistant display name, persona, secret settings entry, memory controls, voice engine, message/WhatsApp announcements, auto-scroll, language, app updates, call announcements, driving mode |
| 11 | Secret settings | Friendly/Romantic/18+ persona tiers, age-gating and policy boundaries; no explicit sexual content or unsafe age bypass |
| 12 | Skills | Installed skill list, skill store, refresh, install/remove, permissions and trust review |
| 13 | Sub-agents | Built-in agent plan, default model routing, provider selection, custom OpenAI-compatible endpoints, rate-limit fallback, provider priority |
| 14 | Email | SMTP configuration, app-password field, sender identity, connection test, delete credentials, signature |
| 15 | Messages / WhatsApp | Message alerts, notification reading toggle, selected apps, WhatsApp integration status, groups/reports; auto-reply only through permitted official APIs and explicit user consent |
| 16 | Social media | Handle, platform selection, caption style, daily story generation, auto-post toggle, scheduled posts, consent and preview before publishing |
| 17 | Connectors | Search/filter, provider catalogue (Drive, GitHub, Vercel, Notion, Telegram, Todoist, GitLab, Linear, etc.), connect/disconnect, encrypted local credentials, scope display |
| 18 | Advanced settings | Theme, appearance, behaviour, typing; Voice Guardian, face recognition, Emergency SOS, Touch Guard, lost-phone finder, Screen Lock, permissions, event triggers |
| 19 | Backup & restore | Export/share backup, import/restore, item counts, merge-only/idempotent restore, exclude secrets/licence/biometrics/voiceprints |
| 20 | Optional providers | Maps/Places key, web search providers and fallback, image generator catalogue, add/test provider, no-key free search fallback where available |
| 21 | Battery saver | Battery saver, keep wake word, screen understanding, voice guardian sentence checks, 3D orb/character, explain trade-offs |
| 22 | Assistant rules | Add/edit/delete user rules, activation timing, rule precedence, never override permissions or safety checks |

## Cross-cutting modules

### Chat and AI
- Provider abstraction with Gemini first; OpenAI-compatible custom endpoints as optional adapters.
- Model discovery/configuration, provider health checks, request timeout/retry with bounded backoff, streaming, cancellation, usage/error display.
- Persistent conversations, rename/archive/delete/export, attachments, context limits, message retry.
- No fabricated assistant replies when no provider is configured.

### Voice
- Push-to-talk first; optional wake word only after explicit microphone/foreground-service consent.
- Speech recognition, text-to-speech, barge-in, mute, audio route selection, lifecycle-safe foreground service, visible microphone indicator.
- Battery saver must stop optional continuous listening and explain the effect.

### Memory and agents
- User-controlled memory view/edit/delete/export; explicit save/forget controls.
- Local-first storage and opt-in sync; semantic search only when an embedding provider is configured.
- Agent task plans, step progress, cancellation, tool permission prompts, execution history, bounded retries.

### Device and automation
- Android intents and supported public APIs before AccessibilityService.
- Accessibility must be optional and user-enabled in system settings; task-scoped, visible, cancellable, no password/OTP capture, and confirmation for send/call/purchase/delete/share.
- Calls, SMS, contacts, notifications, camera, location, files, Bluetooth, overlay and default-assistant role each require a feature-specific permission gate.
- Emergency SOS must be explicit, testable, and never send messages/call contacts without user setup and confirmation.

### Integrations and backend
- OAuth integrations with state/PKCE, redirect validation, token encryption, revocation and disconnect cleanup.
- SMTP credentials encrypted locally; test connection without exposing secrets.
- Social publishing and WhatsApp automation only through documented official provider APIs; otherwise offer draft/open-app handoff, not fake auto-post.
- Backend services (if introduced) require authenticated APIs, per-user isolation, rate limits, audit events, secret management, retention controls and deployment documentation.

### Privacy, backup and safety
- Backup format versioning, integrity check, preview, selective restore and duplicate-safe merge.
- Exclude API keys, OAuth tokens, app passwords, biometric templates, voiceprints and sensitive notification contents by default.
- Notification content stays on-device by default and is never silently uploaded.
- Face recognition must use supported on-device APIs and avoid claiming identity certainty.
- Location sharing, lost-device and SOS are opt-in and show exactly what will be sent and to whom.

## Delivery phases and acceptance gates

1. **Foundation and navigation:** app shell, theme, navigation, settings registry, permission-status UI, persistence, accessibility semantics.
2. **Core AI:** secure provider settings, real Gemini adapter, streaming chat, Room history, attachments, cancellation, tests.
3. **Voice and memory:** push-to-talk, TTS, user-controlled memory, learned-task records and backup.
4. **Device features:** opt-in permission-gated intents, notification listener, accessibility task runner, safety confirmations.
5. **Tools and connectors:** browser/search, files, documents, terminal, skills, OAuth connectors, custom model providers.
6. **Communications and scheduling:** email, notification workflows, calendar/reminders, official messaging integrations, social drafts/scheduling.
7. **Safety and resilience:** SOS, lost-device, screen/touch guard, battery saver, privacy controls, audit log.
8. **Release verification:** unit/instrumentation tests, Android 16 physical-device checks, permission review, dependency/license review, release signing and CI artifact.

A phase is complete only when UI, persistence/backend, permissions, failure handling, tests, and documentation all pass. Screenshot presence alone is not acceptance evidence.

## Current repository baseline (verified during inventory)
The repository currently has a single Compose activity foundation and CI build workflow plus audit/architecture documents. The chat screen explicitly states that no AI model is connected. The screenshot inventory therefore represents a target backlog, not already-implemented functionality. The original screenshot app's backend source was not included in the decompiled APK archives; KayAI backend work must be independently designed.
