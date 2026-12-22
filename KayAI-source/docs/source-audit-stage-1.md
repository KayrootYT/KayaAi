# Maya archive review — Stage 1 evidence

## Inputs and integrity

The two user-supplied archives were inspected in the active runtime:

| Archive | ZIP entries | Uncompressed bytes | Source volume |
|---|---:|---:|---:|
| `decoded_review.zip` | 17,025 | 186,195,498 | 15,763 Smali files; 321 XML files |
| `jadx_source_review.zip` | 13,113 | 114,349,364 | 11,851 Java files; 333 XML files |

Both passed Python `ZipFile.testzip()`; no corrupt ZIP member was reported. Text line totals previously counted were 5,943,590 and 1,170,865 respectively. These are raw archive line counts, not a semantic review of every line.

## Critical boundary: no original backend or Android project

Neither archive contains Gradle project files, a Gradle wrapper, original Kotlin/Java project sources, backend/server source, database migrations, deployment configuration, or environment templates. These are APK decompilation/resource archives. Client endpoint strings and adapters do not reveal the server implementation. KayAI must implement its own backend where hosted functionality is required.

JADX output is decompiled code and can contain reconstruction errors. Smali is a closer representation of compiled bytecode, but still does not replace original source or runtime tests.

## Confirmed application facts

- Package: `com.getmaya.android`.
- Manifest: 54 permission entries, 19 activities, 20 services, 27 receivers and 3 providers.
- There are 33 Java files in the explicit `com.getmaya.android` namespace; the larger Java total includes Android/Google/vendor libraries and obfuscated `defpackage` classes.
- Resource archive contains 17 native `.so` libraries, 14 TFLite models, voice OGG assets, macro JSON and licence notices.
- App-owned classes include `MainActivity`, voice recognition/interaction services, accessibility and notification listener services, face-lock activities, scheduled-task receivers, TapSend activities, wallpaper service, terminal components and workers.

## Cross-checked finding: recognition service is not a working recognizer in the decompiled implementation

`MayaRecognitionService.onStartListening()` calls `RecognitionService.Callback.error(8)` and returns. `onCancel()` and `onStopListening()` are empty. The same behavior is visible in both JADX Java and the matching Smali method. This is a verified behavior of this particular service class in the supplied APK; it does **not** prove that every other voice path in Maya is nonfunctional. KayAI must implement and test its own recognizer lifecycle rather than copying this stub.

## Accessibility service: high-impact capability

`MayaAccessibilityService.java` is 2,122 decompiled lines. The matching service XML declares:
- `canRetrieveWindowContent=true`
- `canPerformGestures=true`
- `canTakeScreenshot=true`
- interactive-window retrieval and view-ID reporting flags

The class contains screen-tree extraction, node lookup, text matching, gestures and event lifecycle methods. This is powerful user-device access. KayAI must keep this feature separately opt-in, show a persistent/clear enabled state, scope actions to a user-approved task, and require confirmation before sending messages, making purchases, deleting data or other high-impact actions.

## Built-in macro evidence

The supplied `builtin_macros.json` declares five macros and 63 steps. The flows open ChatGPT/Gemini, enter prompts, wait for generation text, save generated media, or read a response screen. They rely on third-party app UI labels and timing. They are not evidence that Maya owns the model-generation backends. Such UI automation is brittle and must not be the only provider integration path in KayAI.

## Network security observation

The decoded `network_security_config.xml` sets `cleartextTrafficPermitted=true` at the base configuration, while several named domains explicitly disable cleartext and configure certificate pins. The presence of a permissive base policy is a reason to inspect every network path; it is not by itself proof that sensitive traffic was sent over HTTP. KayAI defaults to cleartext disabled and HTTPS-only APIs.

## Feature families evidenced in resources/classes

- AI/model provider configuration and remote model routing.
- Voice interaction, recognition, wake-word/VAD/AEC, STT/TTS and voice personas.
- Memory/semantic search and agentic workflows.
- Browser, web search, maps and research integrations.
- Accessibility automation, app launching and macro execution.
- Notification handling, app lock/face lock, screen/touch guard, SOS and find-phone.
- Calls, SMS, contacts, email, WhatsApp-related flows and autoreply.
- Files, photos, documents, backup, scheduled tasks and reminders.
- TapSend/NFC transfer, terminal integration and wallpaper service.

A resource string or class name is evidence of a code path or configuration surface, not proof that the feature is complete or functional in every build.

## Security and reliability design constraints for KayAI

1. No blanket sensitive permissions at onboarding; request each only after the user enables its feature.
2. No background microphone, accessibility, SMS/call, contacts, location or overlay capability silently enabled.
3. Explicit approval for actions that send, publish, call, install, delete, pay or share private data.
4. Show task progress, current step, cancellation and failure details for all long-running work.
5. Encrypt locally stored credentials with Android Keystore; never embed provider secrets in the APK or Git.
6. Use per-user authorization and isolation in any hosted backend.
7. Audit exported components, deep links, notification actions and intent inputs before release.
8. Verify native-library/model licences, ABI compatibility, integrity, memory, thermal behavior and Android 16 behavior.

## Still outstanding

- Map every app-owned/obfuscated class reachable from manifest and feature entry points to corresponding Smali methods.
- Review all relevant request/response schemas, endpoint use, token lifecycle, storage, cancellation and exception paths.
- Cross-check decompiler warnings and ambiguous control flow against Smali.
- Review all model/native binary licences and runtime requirements.
- Complete the feature → screen → setting → permission → backend → test matrix.
- Implement the KayAI backend and app, then run build, unit, integration, security and physical-device tests.

**Status: Stage 1 inventory and selected cross-checks only. This is not a complete line-by-line semantic audit and is not a KayAI release verification.**
