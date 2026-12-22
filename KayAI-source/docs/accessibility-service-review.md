# Accessibility service review — focused pass

## Files and cross-checks

- JADX: `sources/com/getmaya/android/automation/MayaAccessibilityService.java` (2,122 lines).
- Smali: `smali/com/getmaya/android/automation/MayaAccessibilityService.smali`.
- Service XML: `res/xml/accessibility_service_config.xml`.

The XML explicitly enables interactive-window content retrieval, gestures and screenshots. It subscribes to `typeWindowStateChanged` and requests view IDs.

## Observed method map

| Method | Observed behavior in JADX | Status |
|---|---|---|
| `F()` | Builds a screen-text representation starting at `getRootInActiveWindow()`. | Behavior visible; helper traversal still needs tracing |
| `E(query, flag)` | Collects visible accessibility nodes, derives node records and applies text search. | Behavior visible; helper semantics need tracing |
| `q(viewId)` | Finds accessibility nodes by view ID and prefers visible/eligible nodes. | Behavior visible |
| `r()` | Finds focused editable node, then falls back to candidate editable nodes. | Behavior visible |
| `I(node, text)` | Refreshes a node and compares its text using a helper that receives the node's password flag; falls back to a focused/editable node. | Behavior visible; helper implementation needs tracing |
| `S(x1,y1,x2,y2,duration)` | Builds and dispatches a gesture stroke. | Behavior visible |
| `T(x,y)` | Dispatches a short point gesture and updates a cursor/indicator if accepted. | Behavior visible |
| `onAccessibilityEvent(event)` | Receives accessibility events; detailed event routing remains in the full source review queue. | Lifecycle identified |
| `onServiceConnected()` | Sets service state, attempts a platform input-method flag change on selected API levels, registers a screen-off receiver and notifies another component. | Behavior visible; compatibility review pending |
| `onUnbind(intent)` | Logs unbind, unregisters its screen-off receiver, clears active-service state and posts a UI/cursor reset. | Behavior visible |
| `x()` | Reads default input method and enabled input method package names; caches the result for 60 seconds. | Behavior visible; purpose and data use need tracing |

## JADX decompilation caveat confirmed against Smali

JADX emits `UnsupportedOperationException("Method not decompiled")` placeholders for four coroutine methods in this class:

| Method | JADX output | Matching Smali body |
|---|---|---:|
| `R(AccessibilityNodeInfo, String, Continuation)` | Placeholder | 229 lines / 122 non-directive instructions |
| `a0(AccessibilityNodeInfo, String, DH2, Continuation)` | Placeholder | 507 lines / 269 non-directive instructions |
| `c(String, Continuation)` | Placeholder | 123 lines / 64 non-directive instructions |
| `t(AccessibilityNodeInfo, String, Continuation)` | Placeholder | 263 lines / 140 non-directive instructions |

These are real bytecode method bodies in Smali, not empty methods. The decompiler placeholder must not be mistaken for an exception thrown by the installed APK. Their precise semantics still need Smali control-flow reconstruction and cross-reference tracing.

## Risks and KayAI design response

- Screen text and screenshots can contain messages, account details, authentication codes, health/financial data and other private content. Do not store or upload screen content by default.
- Accessibility must be an optional user-enabled capability with an in-app explanation, OS settings hand-off, current enabled-state indicator and immediate disable path.
- Scope each automation run to an explicit user request and approved target app/task. Avoid continuous screen collection.
- Show a visible task timeline and a cancel/stop control while automation is active.
- Require confirmation for messages, calls, purchases, posting, sharing, deleting or other consequential actions.
- Do not inspect password fields or collect credentials. Redact sensitive screen content before any optional local diagnostic record.
- Re-check the active window and target node before each gesture; abort if the target app/window changes unexpectedly.
- Bound retries and waits; every wait must be cancellable and time-limited.
- Test TalkBack coexistence, font scaling, Android 16 behavior, OEM variations and service disable/revoke behavior.

## Remaining work

Reconstruct and cross-reference the four Smali coroutine methods, inspect the full event handler and gesture/action call sites, trace all callers and persisted data, and identify the exact UI controls that enable or invoke the service. This focused pass is not a complete review of the entire accessibility class.
