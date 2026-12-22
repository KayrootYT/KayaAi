# KayaAi

KayaAi is an original, native Android AI assistant project. It is being developed from a clean-room feature study of the supplied Maya APK decompilation archives. It does **not** reuse Maya branding, proprietary source, voice recordings, model weights, or unclear-licence assets.

## Current status

- [x] Both supplied ZIP archives pass integrity checks.
- [x] Initial archive inventory and application-owned source map.
- [x] Initial risk and capability inventory.
- [ ] Full semantic audit of every relevant app-owned and obfuscated method.
- [ ] Complete feature → screen → setting → permission → backend → test matrix.
- [x] Initial BYOK AI provider routing: Gemini, OpenAI, OpenRouter, DeepSeek, Groq, Together AI, Mistral, xAI, NVIDIA NIM and DeepInfra (CI/device verification pending).\n- [ ] Remaining KayAI Android feature implementation and physical-device testing.
- [ ] KayAI-hosted backend implementation and deployment (OAuth, remote memory, task queue and push; not present in Maya APK archives).
- [ ] Release, privacy, licensing and security verification.

See [docs/source-audit-stage-1.md](docs/source-audit-stage-1.md) and [docs/architecture.md](docs/architecture.md).

## Project principles

1. No feature is complete without a discoverable UI entry point.
2. Every configurable feature has a Settings control.
3. Permission-requiring features explain the permission and show its current state.
4. Background work exposes progress, status, cancellation and errors.
5. High-impact actions require clear user approval.
6. Local-first functionality remains usable without a hosted backend.
7. No API secrets are embedded in the APK or committed to Git.

## Build

Open the repository in Android Studio and run the `app` configuration. CI builds the debug APK on pushes and pull requests.

The first client milestone is a buildable Compose shell. AI provider connectivity is intentionally not simulated: until a provider is configured, the app must say that no model is connected rather than returning fabricated assistant answers.

## Source archive limitation

The supplied files are decoded APK resources/Smali and JADX decompilation, not the original Android Studio project or Maya server repository. Decompiled output may be incomplete or inaccurate. Findings are recorded with that limitation.


## AI provider setup

Open **Settings → AI provider**, enter a provider ID (`gemini`, `openai`, `openrouter`, `deepseek`, `groq`, `together`, `mistral`, `xai`, `nvidia` or `deepinfra`), save the selection, add that provider's own API key, then run **Test connection**. Keys are encrypted on-device with Android Keystore. Provider usage may cost money; KayAI does not bundle provider credits. The app calls these provider APIs directly; it does not yet have a hosted KayAI API gateway.
