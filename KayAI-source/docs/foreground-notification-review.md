# Foreground assistant and notification listener — focused inventory

## Foreground service

Smali source: `decoded/smali/com/getmaya/android/core/MayaForegroundService.smali`.

- Size: 59,085 lines, approximately 1.28 MB of Smali text.
- The class has a very large method surface, including 4 lifecycle methods and hundreds of helper/continuation methods.
- Manifest declares `foregroundServiceType="microphone|camera|mediaProjection|dataSync"`.
- `onCreate()` initializes shared service state and launches asynchronous setup work.
- `onStartCommand(intent, flags, startId)` is 2,612 Smali lines and routes many intent/service states.
- `onDestroy()` clears multiple global/shared references and lifecycle state.
- `onTaskRemoved()` has logic to decide whether the assistant should be re-armed/restarted.

This service needs a dedicated pass over intent actions, notification channel/foreground notification, microphone/camera/media-projection start gates, Android-version restrictions, stop paths, task removal and cancellation. Because the class is heavily obfuscated, names alone do not prove the meaning of every helper.

## Notification listener

JADX source: `MayaNotificationListener.java` (731 lines).

Observed behavior:
- `onListenerConnected()` marks the listener active and processes current active notifications.
- `onListenerDisconnected()` clears active state and requests a rebind.
- `onNotificationPosted()` ignores null/filtered notifications and routes the rest to a processor.
- `onNotificationRemoved()` clears an in-memory call-related state for call-category notifications.
- The processor reads notification extras including `android.title` and `android.text`, examines notification category, ranking, flags and actions, and calls other application helpers.

Notification titles/text can include private messages, OTPs, account alerts and personal information. KayAI should not collect notification content by default. A future notification feature must be user-enabled per purpose, show what categories are processed, keep content local unless the user explicitly requests an action, and avoid retaining notification text in logs/analytics.

## Current audit conclusion

Both components are present and have substantial implementation paths. Their existence is not evidence that all flows are correct, secure or Android-16-compatible. Full method-by-method tracing remains open, especially for the foreground service's intent dispatcher and notification listener's message/call classification and action handling.
