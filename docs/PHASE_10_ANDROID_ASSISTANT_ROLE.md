# Phase 10 — Android default assistant integration

## Implemented
- Added Android VoiceInteractionService and VoiceInteractionSessionService declarations.
- System assistant invocations route into Kaya's existing MainActivity voice entry point.
- The integration reuses the shared voice pipeline; it does not open a second microphone capture loop.
- The Settings assistant section exposes the Android assistant-role status and a user-initiated system role request on Android 10+.
- Older Android versions open the system default-app settings as a manual fallback.
- Android controls the role grant. Kaya never silently changes the default assistant.

## Limits and safety
- The assistant role is optional. In-app voice, overlay and wake-word entry points remain available when the role is not granted.
- Keyguard launch is not enabled; the user must unlock before Kaya opens the voice screen.
- Android/OEM behavior for long-press gesture and role availability varies.
- A successful role grant does not bypass microphone permission, foreground-service restrictions, model availability or explicit confirmation for consequential actions.

## Verification
- CI must pass Android unit tests and debug APK build.
- Physical-device validation remains required for RoleManager prompt, assistant gesture, lock-screen behavior, and fallback on supported Android versions.

## CI trigger
- The Android build workflow is configured for `main`, `voice-engine/**` and `fix/**` push branches; this phase uses a `fix/**` branch so its automated validation runs.
