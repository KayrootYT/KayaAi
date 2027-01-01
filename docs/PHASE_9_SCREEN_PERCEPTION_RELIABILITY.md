# Phase 9 — Screen Perception Reliability

## Implemented in this change
- Added a pure fail-closed geometry policy for Accessibility screen targets.
- Rejects empty/inverted, tiny, off-screen and oversized target bounds before tapElement attempts a click or coordinate fallback.
- Rejected targets invalidate the current screen snapshot and require a fresh READ_SCREEN instead of guessing.

## Automated verification
- Unit tests cover valid controls, off-screen and invalid bounds, tiny targets, invalid display metrics, and oversized container bounds.
- Android CI must pass unit tests and debug APK build before merge.

## Remaining acceptance work
- Physical Android 16 validation is still required for status/navigation bars, display cutouts, rotation, split-screen, display scaling and OEM overlays.
- Add screenshot-to-display coordinate calibration only after collecting verified device metrics; do not assume screenshot and accessibility coordinate spaces are identical.
- Post-action verification must confirm the intended UI state, not merely that Android accepted a gesture.
- No sensitive app, password, OTP or payment screen automation is enabled by this phase.
