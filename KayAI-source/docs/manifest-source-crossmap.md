# Manifest-to-source cross-map — Stage 1

## Coverage result

The JADX archive has 33 Java files under `com.getmaya.android`. The manifest declares 69 app-owned component entries across 19 activities, 20 services, 27 receivers and 3 providers (component entries may include SDK components in the overall totals). Comparing each app-owned manifest class path against the two archives found:

- 33 app-owned Java files present in JADX.
- 21 manifest-declared app-owned classes without a matching JADX Java file.
- All 21 of those classes have a matching Smali file in `decoded_review.zip`.

Therefore, a missing JADX class is not evidence that the APK component is missing. For those classes, Smali is the current source of truth available in these archives and needs method-by-method review.

## JADX app-owned Java inventory

| Source | Feature area | Review status |
|---|---|---|
| `MainActivity.java` | Main app shell | Inventory only; full method review pending |
| `assistant/MayaRecognitionService.java` | Speech recognition | Cross-checked Java + Smali; returns error 8 |
| `assistant/MayaVoiceInteractionService.java` | Voice assistant integration | Inventory only |
| `assistant/MayaVoiceInteractionSessionService.java` | Voice session | Inventory only |
| `agentic/ondevice/PcmSink.java` | On-device audio | Inventory only |
| `agentic/ondevice/PocketTtsNative.java` | Native TTS bridge | Inventory only |
| `agentic/HunterSttNative.java` | Native STT bridge | Inventory only |
| `voice/barge/Aec3Native.java` | Echo cancellation | Inventory only |
| `data/memory/search/MemEmbedNative.java` | Memory embeddings | Inventory only |
| `data/wiki/WikiWorker.java` | Background knowledge sync | Inventory only |
| `ui/facelock/FaceLockActivity.java` | Face lock | Inventory only |
| `ui/facelock/WatchmanActivity.java` | Lock monitoring | Inventory only |
| `ui/UnlockActivity.java` | Unlock flow | Inventory only |
| `telemetry/OpsUploader.java` | Telemetry upload | Inventory only |
| `ring/RingActivity.java` | Alarm/ring UI | Inventory only |
| `ring/RingActionReceiver.java` | Alarm actions | Inventory only |
| `notify/NoticeWorker.java` | Notifications | Inventory only |
| `scheduled/TaskAlarmReceiver.java` | Scheduled tasks | Inventory only |
| `core/engine/turn/TurnNative.java` | Native turn detection | Inventory only |
| `core/AssistantNudgeReceiver.java` | Assistant nudges | Inventory only |
| `core/DrivingOffReceiver.java` | Driving mode | Inventory only |
| `findphone/FindPhoneStopReceiver.java` | Find-phone stop action | Inventory only |
| `automation/MayaAccessibilityService.java` | Screen automation | 2,122 lines; method inventory captured; detailed review pending |
| `automation/MayaNotificationListener.java` | Notification access | Inventory only |
| `social/SocialAlarmReceiver.java` | Social scheduling | Inventory only |
| `termux/live/TerminalStopReceiver.java` | Terminal session | Inventory only |
| `termux/TermuxPermissionActivity.java` | Terminal permission UI | Inventory only |
| `termux/TermuxResultReceiver.java` | Terminal result callback | Inventory only |
| `tapsend/TapReceiveActivity.java` | TapSend receive | Inventory only |
| `tapsend/TapSendActivity.java` | TapSend send | Inventory only |
| `tapsend/TapShareActivity.java` | TapSend share entry | Inventory only |
| `wallpaper/MayaWallpaperService.java` | Wallpaper service | Inventory only |
| `R.java` | Generated resource symbols | Generated output; not business logic |

## Manifest-declared classes that require Smali-first review

The following 21 components do not have matching JADX Java files, but do have matching Smali files:

### Activities
- `relay/SendToPcActivity`
- `ui/browser/BrowserActivity`
- `applock/voice/OwnerFingerprintActivity`
- `assistant/MayaAssistActivity`
- `connectors/OAuthRedirectActivity`
- `ui/ScreenCapturePermissionActivity`
- `core/WakeRearmActivity`
- `scheduled/TaskWakeActivity`
- `ui/terminal/TerminalReelActivity`

### Services
- `core/MayaForegroundService`
- `tapsend/TapHceService`
- `tapsend/TapTransferService`
- `push/MayaMessagingService`

### Receivers
- `tapsend/TapActionReceiver`
- `core/ReminderReceiver`
- `play/PlayActionReceiver`
- `marketing/MarketingAlarmReceiver`
- `core/PhoneStateReceiver`
- `core/MicCaptureReceiver`
- `data/memory/search/MemSearchBenchReceiver`
- `core/BootReceiver`

## Detailed review queue

Priority order for next passes:

1. `MayaForegroundService` (large Smali class; foreground microphone/camera/media-projection/data-sync lifecycle).
2. `MayaAccessibilityService` (screen content, screenshot, gesture, cancellation and event lifecycle).
3. `MayaNotificationListener` (notification content, actions and access boundaries).
4. `OAuthRedirectActivity` and connector token paths.
5. `TapHceService` / `TapTransferService` and all transfer receivers.
6. `BrowserActivity` and WebView/navigation/download/security paths.
7. Face/app-lock and biometric activities.
8. Boot, alarm, reminder, phone-state and microphone-capture receivers.
9. Native JNI wrappers and corresponding ABI libraries.

For each class, the audit must record method signatures, external calls, permissions, persisted state, cancellation/error behavior and corresponding UI/settings entry points. Decompiled control flow is cross-checked with Smali wherever reconstruction is ambiguous.
