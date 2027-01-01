# Phase 4 — Screen Understanding Audit & Session Scoping

## Existing runtime (verified)
- `KayaScreenCapture`: user-consented MediaProjection (`requestIntent`), one persistent `VirtualDisplay` (downscaled to ≤1280 px width, JPEG q72), `MediaProjection.Callback.onStop` releases display, `stop()` releases projection, `isSensitivePackage` blocks banking/UPI/password/OTP packages.
- `KayAiAccessibilityService.captureScreenshotJpeg`: Android 11+ `takeScreenshot` fallback for active tasks.
- `KayaVisionClient`: optional cloud vision (`locateElement`, `analyzeImage`) using a user-saved Gemini key; no silent upload (only invoked by explicit `VISION_TAP` / `CAPTURE_AND_ANALYZE` actions during a task).
- `KayaAgentDashboardActivity`: 1 Hz consented live preview for diagnostics.

## Phase 4 hardening
- `captureBestFrame` now requires an **active user-approved task** (`KayaScreenTaskState.snapshot().isActive`) OR a live consented MediaProjection session; no opportunistic screen grabs outside a session.
- `KayaScreenCapture.stop()` is called when a task completes, fails, is cancelled or when a spoken "ruko/bas/stop" arrives (`KayaAssistantCoordinator`, `KayAiActionEngine`, `MayaOverlayService`, `MainActivity` event collectors).
- `KayaCapabilityRegistry.SCREEN_CAPTURE` in Diagnostics now reports real consent-session state instead of merely OS version.
- Unit test covers sensitive-package exclusion.

## Limitations (honest)
- No local OCR model is bundled (plan permits ML Kit subject to dependency/licence review); text understanding uses the Accessibility tree locally, with optional user-keyed Gemini vision for icons/WebViews/canvas.
- Android intentionally blocks capture of secure windows (password/OTP/payment); `isSensitivePackage` fails closed.
- Screen frames are encoded in memory for the single action and are not persisted to disk or chat history.
