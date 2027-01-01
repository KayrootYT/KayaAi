# Phase 7 — Phone Capabilities Audit

## Existing verified capabilities (`PhoneActionDispatcher` / `PhoneControl` / `KayaShortcuts`)
- App launch & app search (`PhoneActionCommandRouter`, `KayaInstalledAppsScanner`), Android settings shortcuts (Wi-Fi, Bluetooth, alarms, Accessibility, general).
- Contacts lookup with `READ_CONTACTS` permission, dialer preparation via `ACTION_DIAL` (does **not** place calls silently; dangerous commit gated by `PhoneConfirmationPolicy`).
- SMS/WhatsApp compose with confirmation before sending.
- Reminders/calendar via `ReminderScheduler` + system `ACTION_SET_ALARM` (skip-UI).
- Torch, volume, notifications panel, global navigation, camera (`KayaCameraActivity` explicit session), location only on request.
- Quick Settings tile & Home widget (`KayaShortcuts`).

## Phase 7 additions
- **Share sheet**: `share <text>` / `share kar <text>` opens `Intent.createChooser(ACTION_SEND, text/plain)` — user picks the target and sends; Kaya never auto-shares or guesses a recipient.
- `KayaCapabilityRegistry` now exposes `CONTACTS`, `CAMERA`, `SHARE_SHEET` live status in Diagnostics (precondition checks can use these).
- Unit test for share text parsing.

## Limitations
- File picker / document sharing UI is not yet a dedicated voice workflow; sharing arbitrary files would require a foreground picker consent flow.
- Notification access listener is optional and not enabled by default; Kaya opens the notification panel rather than reading private notifications.
