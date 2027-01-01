package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.PhoneActionDispatcher
import com.kayai.assistant.PhoneControl
import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillSafety
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.reminders.ReminderScheduler

/**
 * Parses and executes optional, model-authored Kaya action directives.
 * Directives are stripped from visible UI and TTS output just like emotion tags.
 */
data class KayAiActionCommand(val type: String, val payload: String)

data class KayAiActionParseResult(
    val text: String,
    val actions: List<KayAiActionCommand>
)

/** Parsed `WAIT_FOR_TEXT:text|appear|disappear|seconds` action payload. */
data class WaitForTextSpec(
    val text: String,
    val waitForAppear: Boolean,
    val timeoutMs: Long
) {
    val timeoutSeconds: Long get() = timeoutMs / 1_000L
}

object KayAiActionEngine {
    private val directive = Regex(
        """\[\[KAYA_ACTION:([A-Z_]+):([^\]\r\n]{1,800})\]\]""",
        RegexOption.IGNORE_CASE
    )
    private val directiveLike = Regex("""\[\[KAYA_ACTION:[^\]\r\n]{0,820}\]\]""", RegexOption.IGNORE_CASE)

    /**
     * Single source of truth for actions that drive the screen / mission loop.
     * Shared by authorization here and by the mission-loop entry check in FeatureAiService.
     */
    val SCREEN_ACTION_TYPES: Set<String> = setOf(
        "READ_SCREEN", "TAP_ID", "CLICK_TEXT", "CLICK_DESCRIPTION", "CLICK_POINT", "VISION_TAP",
        "SCROLL", "TYPE_TEXT", "PRESS_ENTER", "GLOBAL_ACTION",
        "OPEN_APP", "OPEN_URL", "BROWSER_SEARCH", "WAIT", "WAIT_FOR_TEXT", "VERIFY_TEXT", "CAPTURE_AND_ANALYZE",
        "LONG_PRESS", "SWIPE", "FIND_UI", "RUN_MACRO"
    )

    fun isScreenActionType(type: String): Boolean = type in SCREEN_ACTION_TYPES

    fun instructions(): String = """
        SCREEN AGENT PROTOCOL (work like a careful mission executor):
        - One step at a time: emit at most ONE screen action tag per reply and wait for its result.
        - Read current screen elements with numbered #ids: [[KAYA_ACTION:READ_SCREEN:current]]
        - Tap an element by its #id from the latest screen list: [[KAYA_ACTION:TAP_ID:3]]
        - Screen changes invalidate old ids. If a result says stale, call READ_SCREEN again; never reuse old numbers.
        - Prefer TAP_ID or CLICK_TEXT over CLICK_POINT. Use VISION_TAP when an icon/button has no text label or is inside a WebView/canvas; use CLICK_POINT only as a last resort.
        - Pick the simplest route first: for live info (like temperature/weather/news), answer directly from verified background web/weather data when available instead of opening apps; only open an app or Google search if background data fails or the user explicitly asks.
        - During a screen mission only, if a result says Screen Agent/accessibility is OFF or the app is blocked, stop retrying and report the exact setting ONCE. Never mention screen permissions for direct tasks (alarm, reminder, call, music, app open).
        - Verify after every tap/type/scroll (READ_SCREEN or VERIFY_TEXT) before claiming the task is done.
        - Built-in screen macros fix fast, reliable workflows for common app tasks. Use one when the user's request matches its intent: [[KAYA_ACTION:RUN_MACRO:chatgpt image|a cute cat in space]]
          Available macros: ${KayaBuiltinMacros.summaryForPrompt()}
        - If an action fails, try a different route or report the exact failure; never pretend success.
        - NEVER reply with only progress narration like "ruko", "check karke batati hoon", "dekh rahi hoon". Either emit the next action tag now, or give the verified final answer/blocker.

        Phone control & self-learning action tags (use ONLY when the user genuinely asks for an action or shares a lasting personal fact/preference):
        - Open any app: [[KAYA_ACTION:OPEN_APP:WhatsApp]]
        - Open an HTTPS page in the browser: [[KAYA_ACTION:OPEN_URL:https://example.com]]
        - Search in the browser: [[KAYA_ACTION:BROWSER_SEARCH:flight Delhi Mumbai 25 January]]
        - Set alarm (24h HH:mm): [[KAYA_ACTION:SET_ALARM:07:30:Wake up]]
        - Save reminder (minutes from now): [[KAYA_ACTION:REMINDER:15:Drink water]]
        - Dial/call contact or number: [[KAYA_ACTION:CALL:Mummy]]
        - Prepare WhatsApp message (always asks user confirmation before sending): [[KAYA_ACTION:SEND_WHATSAPP:Ravi|Main 10 min mein aa raha hoon]]
        - Prepare SMS (always asks user confirmation before sending): [[KAYA_ACTION:SEND_SMS:Mummy|Main theek hoon]]
        - Play/search song or video on YouTube: [[KAYA_ACTION:YOUTUBE_PLAY:Arijit Singh]]
        - General text entry for any app field: [[KAYA_ACTION:TYPE_TEXT:hello]]
         - Tap any visible button/video on current screen: [[KAYA_ACTION:CLICK_TEXT:Play]]
         - Tap an icon by accessibility label: [[KAYA_ACTION:CLICK_DESCRIPTION:More options]]
         - Tap a visible screen coordinate from the screen snapshot: [[KAYA_ACTION:CLICK_POINT:540,1200]]
        - Before a final booking/order/payment, ask for approval: [[KAYA_ACTION:CONFIRM_ACTION:Review and confirm before payment]]
        - Wait for a page/loading state: [[KAYA_ACTION:WAIT:1500]]
        - Wait until specific screen text appears or disappears (best for slow image/video generation, uploads, loading spinners; timeout in seconds, max 600): [[KAYA_ACTION:WAIT_FOR_TEXT:Your video is ready|appear|300]] or [[KAYA_ACTION:WAIT_FOR_TEXT:Creating image|disappear|300]]. Prefer this over repeated WAIT guesses; after it succeeds, WAIT 1-2s if the UI is still animating before tapping.
        - Verify the expected text is visible: [[KAYA_ACTION:VERIFY_TEXT:Search results]]
        - Analyze one live screen frame (works via MediaProjection or Android 11+ Accessibility screenshot): [[KAYA_ACTION:CAPTURE_AND_ANALYZE:Find the Search button and give exact screen text]]
        - Locate & tap an element visually on screen by description: [[KAYA_ACTION:VISION_TAP:Search icon at top right]]
        - Scroll current screen: [[KAYA_ACTION:SCROLL:DOWN]] or [[KAYA_ACTION:SCROLL:UP]]
        - Android navigation: [[KAYA_ACTION:GLOBAL_ACTION:BACK]], [HOME], [RECENTS], [NOTIFICATIONS]
        - Press Enter/Submit in focused field: [[KAYA_ACTION:PRESS_ENTER:submit]]
        - Type text into focused input field on screen: [[KAYA_ACTION:TYPE_TEXT:Hello]]
        - Flashlight: [[KAYA_ACTION:TORCH:ON]] or [[KAYA_ACTION:TORCH:OFF]]
        - Volume: [[KAYA_ACTION:VOLUME:UP]], [[KAYA_ACTION:VOLUME:DOWN]], or [[KAYA_ACTION:VOLUME:MUTE]]
        - Settings screen: [[KAYA_ACTION:SETTINGS:WIFI]] (WIFI, BLUETOOTH, GENERAL, ALARMS, ACCESSIBILITY)
        - Save a lasting fact about the user to Memory: [[KAYA_ACTION:REMEMBER:User's name is Aman]]
        - Forget saved memories matching a topic: [[KAYA_ACTION:FORGET:old office address]]
        - Update the multi-step task plan (one status per step): [[KAYA_ACTION:TODO:completed:Open YouTube | in_progress:Search Arijit Singh | pending:Play song and verify]]
        - Save a new reusable skill when user teaches one: [[KAYA_ACTION:LEARN_SKILL:morning brief|Aaj ke reminders aur notes batao]]
        Rules:
        - Emit action tags at the END of your reply; never mention or explain the tags to the user.
        - Never pretend an action succeeded if you did not emit the matching tag.
        - For SEND_WHATSAPP / SEND_SMS / CALL, briefly confirm in natural speech that you are opening or asking confirmation before sending.
        - Save only genuinely useful, lasting facts with REMEMBER; do not save transient chat noise or secrets/passwords.
        - For 3+ step tasks, emit a TODO plan first and update statuses as steps finish. Mark completed only after real verification.
        - When an uploaded user skill is active and its instructions involve call, message, email, delete or another external action, ask the user for explicit confirmation before emitting action tags for that work.
    """.trimIndent()

    /**
     * Parses `WAIT_FOR_TEXT` payload: `text|appear|300` or `text|disappear|300`.
     * Mode defaults to appear, timeout defaults to 30s and is clamped to 1..600s.
     */
    fun parseWaitForText(payload: String): WaitForTextSpec? {
        val parts = payload.split("|")
        val text = parts.getOrNull(0)?.trim().orEmpty()
        if (text.isBlank()) return null
        val mode = parts.getOrNull(1)?.trim()?.lowercase().orEmpty()
        val waitForAppear = when {
            mode.isBlank() || mode == "appear" || mode == "aana" || mode == "aaye" || mode == "show" -> true
            mode == "disappear" || mode == "gone" || mode == "hide" || mode == "hatao" || mode == "gayab" -> false
            else -> return null
        }
        val seconds = parts.getOrNull(2)?.filter(Char::isDigit)?.toLongOrNull() ?: 30L
        return WaitForTextSpec(
            text = text.take(120),
            waitForAppear = waitForAppear,
            timeoutMs = seconds.coerceIn(1L, 600L) * 1_000L
        )
    }

    fun parse(response: String): KayAiActionParseResult {
        val actions = directive.findAll(response).mapNotNull { match ->
            val type = match.groupValues[1].uppercase().trim()
            val payload = match.groupValues[2].trim()
            if (type.isBlank() || payload.isBlank()) null else KayAiActionCommand(type, payload)
        }.take(12).toList()
        val clean = response.replace(directiveLike, "").replace(Regex("\\s{2,}"), " ").trim()
        return KayAiActionParseResult(clean, actions)
    }

    /** Executes parsed actions on-device and returns human-friendly status lines. */
    suspend fun executeAll(
        context: Context,
        actions: List<KayAiActionCommand>,
        userRequest: String = "",
        finishTask: Boolean = true,
        activeSkill: KayaSkillEntity? = null,
        skillConfirmed: Boolean = false,
    ): List<String> {
        if (actions.isEmpty()) return emptyList()
        if (activeSkill != null && !skillConfirmed &&
            KayaSkillSafety.actionsNeedConfirmation(activeSkill, actions.map { it.type })
        ) {
            KayaSkillConfirmationGate.remember(activeSkill, userRequest, actions)
            return emptyList()
        }
        val authorizationText = if (activeSkill == null) {
            userRequest
        } else {
            userRequest + "\n" + activeSkill.name + "\n" + activeSkill.description + "\n" + activeSkill.instructions
        }
        val notes = mutableListOf<String>()
        // Restore persisted state first so a confirmation stop survives process death and a
        // following "haan" can approve exactly that pending final step.
        runCatching { KayaScreenTaskState.restore(context) }
        val priorStatus = KayaScreenTaskState.snapshot().status
        val finalActionConfirmed = (priorStatus == "Confirmation required" &&
            KayaTaskSafety.isExplicitConfirmation(userRequest)) ||
            KayaTaskSafety.hasExplicitFinalCommit(userRequest)
        KayaScreenTaskState.start(userRequest, actions.size)
        KayaScreenTaskState.persist(context)
        var completed = true
        var rejectedCount = 0
        for ((index, action) in actions.withIndex()) {
            KayaScreenTaskState.awaitIfPaused()
            if (KayaScreenTaskState.cancelled) {
                notes += "Screen task user ne stop kar diya."
                break
            }
            if (KayaScreenTaskState.snapshot().needsConfirmation) {
                completed = false
                break
            }
            KayaScreenTaskState.update(index + 1, actions.size, "${action.type}: ${action.payload.take(90)}")
            KayaAgentNarration.publish(KayaAgentNarration.describe(action.type, action.payload))
            KayaScreenTaskState.persist(context)
            com.kayai.assistant.device.KayaScreenAgentPolicy.record(context, userRequest, "Running", "${index + 1}/${actions.size}: ${action.type}")
            if (!isAuthorizedByUser(action, authorizationText)) {
                rejectedCount++
                completed = false
                continue
            }
            // Deterministic guard: never let the model tap a final Pay / Place Order / Book button
            // without the user's explicit confirmation, even if it forgot CONFIRM_ACTION.
            val finalStepLabel = finalCommitLabelFor(action)
            if (finalStepLabel != null && !finalActionConfirmed) {
                completed = false
                KayaScreenTaskState.requireConfirmation("Final step '${finalStepLabel.take(80)}' ke liye user confirmation chahiye.")
                notes += "Final payment/order/booking step '${finalStepLabel.take(80)}' blocked — user ki explicit confirmation chahiye."
                com.kayai.assistant.device.KayaScreenAgentPolicy.record(
                    context, userRequest, "Confirmation required", "blocked final step: ${finalStepLabel.take(120)}"
                )
                KayaScreenTaskState.persist(context)
                continue
            }
            // Phase 12 action rate limit: bound total device actions per minute.
            if (!com.kayai.assistant.core.KayaActionRateLimiter.allow()) {
                completed = false
                notes += "Action rate limit (30/min) hit — task rok kar user se advice maango."
                KayaScreenTaskState.recordAudit("Action rate limit reached")
                break
            }
            // Phase 6 idempotency: never repeat a consequential committed action
            // (send/call/order/alarm) inside the same task due to a retry or replan.
            if (com.kayai.assistant.core.KayaPlanGuard.isConsequential(action.type)) {
                val signature = com.kayai.assistant.core.KayaPlanGuard.stepSignature(action.type, action.payload)
                if (!KayaScreenTaskState.markCommitted(signature)) {
                    completed = false
                    notes += "Duplicate ${action.type} block hua (idempotency guard) — pehle hi commit ho chuka hai."
                    KayaScreenTaskState.recordAudit("Duplicate consequential action blocked: ${action.type}")
                    continue
                }
            }
            try {
                when (action.type) {
                    "OPEN_APP" -> {
                        val started = System.currentTimeMillis()
                        val res = PhoneActionDispatcher.execute(context, "open ${action.payload}")
                        if (res.message.isNotBlank()) notes += res.message
                        KayaActionMemoryStore.record(
                            context, "open_app", "native_app",
                            res.message.isNotBlank() && !res.message.contains("nahi", true),
                            res.message.ifBlank { "OPEN_APP ${action.payload}" },
                            durationMs = System.currentTimeMillis() - started
                        )
                        // Let the launched window become the active app before the next screen read.
                        kotlinx.coroutines.delay(1_000L)
                    }
                    "OPEN_URL", "BROWSER_SEARCH" -> {
                        val started = System.currentTimeMillis()
                        val safeUrl = if (action.type == "BROWSER_SEARCH") {
                            "https://www.google.com/search?q=" + java.net.URLEncoder.encode(action.payload.take(240), Charsets.UTF_8.name())
                        } else action.payload.trim()
                        val uri = runCatching { java.net.URI(safeUrl) }.getOrNull()
                        val allowed = uri != null && uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
                        if (!allowed) {
                            notes += "Unsafe URL blocked. Sirf HTTPS URL/browser search allowed hai."
                            continue
                        }
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(safeUrl))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        val opened = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                        notes += if (opened) {
                            "Browser page khol di gayi: ${uri.host}"
                        } else "Browser page nahi khul payi."
                        KayaActionMemoryStore.record(
                            context,
                            if (KayaSmartRouter.isWeatherQuery(userRequest)) "weather" else "live_web",
                            "browser_search",
                            opened,
                            if (opened) "Opened ${uri.host} for: ${action.payload.take(80)}" else "Browser open failed",
                            durationMs = System.currentTimeMillis() - started
                        )
                        if (opened) kotlinx.coroutines.delay(1_000L)
                    }
                    "SET_ALARM" -> {
                        val parts = action.payload.split(":", limit = 3)
                        if (parts.size >= 2) {
                            val hh = parts[0].trim().padStart(2, '0')
                            val mm = parts[1].trim().padStart(2, '0')
                            val res = PhoneActionDispatcher.execute(context, "set alarm for $hh:$mm")
                            if (res.message.isNotBlank()) notes += res.message
                        }
                    }
                    "REMINDER" -> {
                        val mins = action.payload.substringBefore("|").substringBefore(":").trim().toLongOrNull()
                        val title = action.payload.substringAfter("|", action.payload.substringAfter(":", "")).trim()
                        if (mins != null && mins in 1..10080 && title.isNotBlank()) {
                            ReminderScheduler.schedule(context, title, System.currentTimeMillis() + mins * 60_000L)
                            notes += "Reminder set: $title"
                        }
                    }
                    "CALL" -> {
                        val msg = PhoneControl.run(context, "call ${action.payload}")
                        if (!msg.isNullOrBlank()) notes += msg
                    }
                    "SEND_WHATSAPP" -> {
                        val name = action.payload.substringBefore("|").trim()
                        val message = action.payload.substringAfter("|", "").trim()
                        if (name.isNotBlank() && message.isNotBlank()) {
                            val msg = PhoneControl.ask(context, name, message, "WhatsApp") { ctx, num, txt ->
                                PhoneControl.sendWhatsApp(ctx, num, txt)
                            }
                            if (!msg.isNullOrBlank()) notes += msg
                        }
                    }
                    "SEND_SMS" -> {
                        val name = action.payload.substringBefore("|").trim()
                        val message = action.payload.substringAfter("|", "").trim()
                        if (name.isNotBlank() && message.isNotBlank()) {
                            val msg = PhoneControl.run(context, "sms bhejo $name ko $message")
                            if (!msg.isNullOrBlank()) notes += msg
                        }
                    }
                    "YOUTUBE_PLAY" -> {
                        val msg = PhoneControl.run(context, "youtube pe ${action.payload} play karo")
                        if (!msg.isNullOrBlank()) notes += msg
                    }
                    "READ_SCREEN" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        if (svc == null) {
                            notes += "Screen padhne ke liye Accessibility ON karo."
                        } else {
                            notes += svc.readScreenElements(1_600)
                        }
                    }
                    "TAP_ID" -> {
                        val started = System.currentTimeMillis()
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) {
                            notes += "Screen tap ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            notes += blocked
                            completed = false
                        } else {
                            val id = Regex("\\d+").find(action.payload)?.value?.toIntOrNull()
                            val msg = if (id == null) "Invalid element id. Pehle READ_SCREEN karo."
                            else svc.tapElement(id)
                            notes += msg
                            KayaActionMemoryStore.record(
                                context, "screen_ui", "accessibility_click",
                                msg.startsWith("Tapped", ignoreCase = true),
                                msg,
                                app = svc.currentPackageName,
                                durationMs = System.currentTimeMillis() - started
                            )
                        }
                    }
                    "CLICK_TEXT" -> {
                        val started = System.currentTimeMillis()
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val firstTap = svc?.clickByText(action.payload) == true
                        val tapped = if (!firstTap && svc != null && svc.isScreenAgentReady()) {
                            // One bounded retry only when dispatch itself failed (never double-tap a successful dispatch).
                            kotlinx.coroutines.delay(300L)
                            svc.clickByText(action.payload)
                        } else firstTap
                        if (tapped) {
                            val msg = if (firstTap) "Tapped: ${action.payload}" else "Tapped after one recovery retry: ${action.payload}"
                            notes += msg
                            KayaActionMemoryStore.record(
                                context, "screen_ui", "accessibility_click", true, msg,
                                app = svc?.currentPackageName.orEmpty(),
                                durationMs = System.currentTimeMillis() - started
                            )
                        } else if (svc == null) {
                            notes += "Screen tap ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else {
                            val blocked = svc.screenAgentBlockReason()
                            if (blocked != null) {
                                completed = false
                                notes += blocked
                            } else {
                                // Automatic Vision fallback when the Accessibility tree cannot find the control.
                                val visionMsg = tryVisionTap(context, svc, action.payload, finalActionConfirmed, started)
                                if (visionMsg != null) {
                                    notes += visionMsg
                                    if (visionMsg.contains("blocked", true) || visionMsg.contains("fail", true) || visionMsg.contains("nahi", true)) {
                                        completed = false
                                    }
                                } else {
                                    KayaActionMemoryStore.record(
                                        context, "screen_ui", "accessibility_click", false,
                                        "Control not found: ${action.payload}",
                                        app = svc.currentPackageName,
                                        durationMs = System.currentTimeMillis() - started
                                    )
                                    notes += "Screen par '${action.payload}' control nahi mila. Naya READ_SCREEN, VISION_TAP, ya exact label do."
                                }
                            }
                        }
                    }
                    "CLICK_DESCRIPTION" -> {
                        val started = System.currentTimeMillis()
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) notes += "Screen tap ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        else if (blocked != null) { completed = false; notes += blocked }
                        else if (svc.clickByDescription(action.payload)) {
                            val msg = "Icon tapped: ${action.payload}"
                            notes += msg
                            KayaActionMemoryStore.record(
                                context, "screen_ui", "accessibility_click", true, msg,
                                app = svc.currentPackageName,
                                durationMs = System.currentTimeMillis() - started
                            )
                        } else {
                            val visionMsg = tryVisionTap(context, svc, action.payload, finalActionConfirmed, started)
                            if (visionMsg != null) {
                                notes += visionMsg
                                if (visionMsg.contains("blocked", true) || visionMsg.contains("fail", true) || visionMsg.contains("nahi", true)) {
                                    completed = false
                                }
                            } else {
                                KayaActionMemoryStore.record(
                                    context, "screen_ui", "accessibility_click", false,
                                    "Icon not found: ${action.payload}",
                                    app = svc.currentPackageName,
                                    durationMs = System.currentTimeMillis() - started
                                )
                                notes += "Screen par '${action.payload}' icon nahi mila. Naya READ_SCREEN ya VISION_TAP karo."
                            }
                        }
                    }
                    "VISION_TAP" -> {
                        val started = System.currentTimeMillis()
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) {
                            completed = false
                            notes += "Screen tap ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            completed = false
                            notes += blocked
                        } else {
                            val visionMsg = tryVisionTap(context, svc, action.payload, finalActionConfirmed, started)
                            if (visionMsg != null) {
                                notes += visionMsg
                                if (visionMsg.contains("blocked", true) || visionMsg.contains("fail", true) || visionMsg.contains("nahi", true)) {
                                    completed = false
                                }
                            } else {
                                completed = false
                                notes += "Vision tap ke liye screenshot ya Gemini API key available nahi hai."
                            }
                        }
                    }
                    "CLICK_POINT" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val metrics = context.resources.displayMetrics
                        val point = KayaFinalSafety.normalizeCoordinate(action.payload, metrics.widthPixels, metrics.heightPixels)
                        val blocked = svc?.screenAgentBlockReason()
                        if (point == null) {
                            notes += "Invalid screen coordinate."
                        } else if (svc == null) {
                            notes += "Screen tap ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            completed = false
                            notes += blocked
                        } else if (svc.tapAt(point.first, point.second)) {
                            notes += "Screen point tapped."
                        } else {
                            notes += "Screen point tap nahi ho paya."
                        }
                    }
                    "SCROLL" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) {
                            notes += "Scroll ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            completed = false
                            notes += blocked
                        } else if (!svc.scrollScreen(!action.payload.equals("UP", true))) {
                            notes += "Screen scroll nahi ho payi."
                        }
                    }
                    "FIND_UI" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val snapshot = svc?.captureUiSnapshot().orEmpty()
                        if (snapshot.isBlank()) {
                            completed = false
                            notes += "Visible UI tree nahi mila. Accessibility permission ya screen awareness check karo."
                        } else {
                            KayaScreenTaskState.verify("UI snapshot captured: ${snapshot.lines().size} visible nodes")
                            notes += snapshot.take(2_800)
                        }
                    }
                    "LONG_PRESS" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        val parts = action.payload.split(",").map { it.trim().toIntOrNull() }
                        if (svc == null) { completed = false; notes += "Long press ke liye Android Settings mein KayaAi ki Accessibility service ON karo." }
                        else if (blocked != null) { completed = false; notes += blocked }
                        else {
                            val ok = parts.size >= 2 && parts[0] != null && parts[1] != null &&
                                svc.longPressAt(parts[0]!!, parts[1]!!)
                            if (ok) notes += "Long press gesture dispatched."
                            else { completed = false; notes += "Long press nahi hua; valid in-screen coordinates check karo." }
                        }
                    }
                    "SWIPE" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        val parts = action.payload.split(",").map { it.trim().toLongOrNull() }
                        if (svc == null) { completed = false; notes += "Swipe ke liye Android Settings mein KayaAi ki Accessibility service ON karo." }
                        else if (blocked != null) { completed = false; notes += blocked }
                        else {
                            val ok = parts.size in 4..5 && parts.take(4).all { it != null } &&
                                svc.swipe(parts[0]!!.toInt(), parts[1]!!.toInt(), parts[2]!!.toInt(), parts[3]!!.toInt(), parts.getOrNull(4) ?: 320L)
                            if (ok) notes += "Swipe gesture dispatched."
                            else { completed = false; notes += "Swipe nahi hua; valid in-screen coordinates check karo." }
                        }
                    }
                    "WAIT" -> {
                        val ms = action.payload.filter(Char::isDigit).take(6).toLongOrNull()
                            ?.coerceIn(100L, 10_000L) ?: 1000L
                        kotlinx.coroutines.delay(ms)
                        KayaScreenTaskState.verify("Waited ${ms}ms")
                        notes += "Waited ${ms}ms for screen update."
                    }
                    "WAIT_FOR_TEXT" -> {
                        val spec = parseWaitForText(action.payload)
                        if (spec == null) {
                            completed = false
                            notes += "WAIT_FOR_TEXT format galat hai. Use: [[KAYA_ACTION:WAIT_FOR_TEXT:Creating image|disappear|300]]"
                        } else {
                            val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                            val deadline = System.currentTimeMillis() + spec.timeoutMs
                            var matched = false
                            var sawAnyScreenText = false
                            while (true) {
                                if (KayaScreenTaskState.cancelled) break
                                val screenText = svc?.captureScreenContext(4_000).orEmpty()
                                if (screenText.isNotBlank()) sawAnyScreenText = true
                                val visible = screenText.contains(spec.text, ignoreCase = true)
                                if (screenText.isNotBlank() && visible == spec.waitForAppear) {
                                    matched = true
                                    break
                                }
                                if (System.currentTimeMillis() >= deadline) break
                                // Poll read-only; delay() keeps cancellation responsive.
                                kotlinx.coroutines.delay(700L)
                            }
                            if (matched) {
                                val what = if (spec.waitForAppear) "appeared" else "disappeared"
                                KayaScreenTaskState.verify("Verified text $what: ${spec.text.take(80)}")
                                notes += "Verified: text '$what' on screen — '${spec.text.take(80)}' (${spec.timeoutSeconds}s window)."
                            } else {
                                completed = false
                                val reason = when {
                                    KayaScreenTaskState.cancelled -> "task stop ho gaya"
                                    !sawAnyScreenText -> "screen text hi nahi mila (Accessibility/Screen awareness ON hai kya?)"
                                    spec.waitForAppear -> "text abhi tak nahi dikha"
                                    else -> "text abhi bhi screen par hai"
                                }
                                notes += "WAIT_FOR_TEXT timeout (${spec.timeoutSeconds}s): '${spec.text.take(80)}' — $reason."
                            }
                        }
                    }
                    "RUN_MACRO" -> {
                        val name = action.payload.substringBefore("|").trim()
                        val param = action.payload.substringAfter("|", "").trim()
                        val macro = KayaBuiltinMacros.byName(name)
                        if (macro == null) {
                            completed = false
                            notes += "Built-in macro '$name' nahi mila. Available: ${KayaBuiltinMacros.all.joinToString(", ") { it.name }}"
                        } else {
                            val params = if (macro.params.isEmpty()) emptyMap()
                            else macro.params.associateWith { param }
                            val result = KayaMacroRunner.run(
                                context = context,
                                match = MacroMatch(macro, params),
                                trackTaskState = false,
                            )
                            notes += result.notes
                            when {
                                result.cancelled -> {
                                    completed = false
                                    notes += "Built-in macro '${macro.name}' user ne stop kiya."
                                }
                                result.ok -> {
                                    if (macro.steps.lastOrNull()?.tool == "read_screen_text") {
                                        notes += "Macro '${macro.name}' complete. Screen answer: ${result.capturedText.take(1_800)}"
                                    } else {
                                        notes += "Built-in macro '${macro.name}' complete."
                                    }
                                }
                                else -> {
                                    completed = false
                                    notes += "Built-in macro '${macro.name}' fail hua: ${result.failedStep ?: "unknown step"}"
                                }
                            }
                        }
                    }
                    "CAPTURE_AND_ANALYZE" -> {
                        val started = System.currentTimeMillis()
                        val pkg = com.kayai.assistant.KayAiAccessibilityService.instance?.currentPackageName.orEmpty()
                        if (com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitiveApp(pkg) ||
                            KayaTaskSafety.isSensitiveFieldLabel(pkg)
                        ) {
                            notes += "Screen capture blocked on sensitive package."
                            continue
                        }
                        val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.kayai.assistant.device.KayaScreenCapture.captureBestFrame(context)
                        }
                        if (jpeg == null) {
                            completed = false
                            notes += "Live screen frame nahi mila — active user-approved task / MediaProjection consent session chahiye (ya Accessibility screenshot ON karo)."
                        } else {
                            val key = com.kayai.assistant.security.SecureSecretStore(context).get("gemini.api_key")
                            if (key.isNullOrBlank()) {
                                completed = false
                                notes += "Vision ke liye Gemini API key saved nahi hai."
                            } else {
                                runCatching {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.kayai.assistant.ai.KayaVisionClient.analyzeImage(jpeg, action.payload, key)
                                    }
                                }.onSuccess {
                                    val summary = it.take(800)
                                    KayaScreenTaskState.verify(summary.take(220))
                                    KayaActionMemoryStore.record(
                                        context,
                                        if (KayaSmartRouter.isWeatherQuery(userRequest)) "weather" else "screen_ui",
                                        "screen_capture",
                                        true,
                                        summary.take(180),
                                        app = pkg,
                                        durationMs = System.currentTimeMillis() - started
                                    )
                                    notes += summary
                                }.onFailure {
                                    completed = false
                                    KayaActionMemoryStore.record(
                                        context, "screen_ui", "screen_capture", false,
                                        "Vision error: ${it.message?.take(120)}",
                                        app = pkg,
                                        durationMs = System.currentTimeMillis() - started
                                    )
                                    notes += "Screen vision fail: ${it.message?.take(160)}"
                                }
                            }
                        }
                    }
                    "VERIFY_TEXT" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val contextText = svc?.captureScreenContext(4_000).orEmpty()
                        if (KayaFinalSafety.mustStop(contextText)) {
                            completed = false
                            KayaScreenTaskState.requireConfirmation("Sensitive or commitment screen detected. User confirmation/login/CAPTCHA required.")
                            notes += "Task stopped: login/CAPTCHA/secret/booking/payment screen detected."
                            continue
                        }
                        var visible = contextText.contains(action.payload, ignoreCase = true)
                        if (!visible) {
                            // Allow a slow UI transition one bounded recovery window, then re-read the live tree.
                            kotlinx.coroutines.delay(450L)
                            val retryText = svc?.captureScreenContext(4_000).orEmpty()
                            if (KayaFinalSafety.mustStop(retryText)) {
                                completed = false
                                KayaScreenTaskState.requireConfirmation("Sensitive or commitment screen detected during verification retry.")
                                notes += "Verification retry stopped by privacy/safety shield."
                                continue
                            }
                            visible = retryText.contains(action.payload, ignoreCase = true)
                        }
                        if (visible) {
                            KayaScreenTaskState.verify("Verified visible text: ${action.payload.take(80)}")
                            notes += "Verified: ${action.payload}"
                        } else {
                            completed = false
                            KayaScreenTaskState.verify("Not visible after one retry: ${action.payload.take(80)}")
                            notes += "Screen verification failed after one retry: '${action.payload}' visible नहीं मिला."
                        }
                    }
                    "CONFIRM_ACTION" -> {
                        val risk = KayaTaskSafety.classify(action.payload)
                        if (risk == KayaTaskSafety.Risk.CONFIRMATION_REQUIRED) {
                            KayaScreenTaskState.requireConfirmation(action.payload)
                            notes += "Final action blocked: '${action.payload}'. Explicit user approval chahiye."
                        } else {
                            notes += "Review action: ${action.payload}"
                        }
                    }
                    "GLOBAL_ACTION" -> {
                        val actionCode = when (action.payload.uppercase()) {
                            "HOME" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                            "RECENTS" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                            "NOTIFICATIONS" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                            else -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                        }
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) {
                            completed = false
                            notes += "Global action ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            completed = false
                            notes += blocked
                        } else {
                            val done = svc.runGlobalAction(actionCode)
                            if (!done) completed = false
                            notes += if (done) "Global action ${action.payload} executed." else "Global action nahi hua."
                        }
                    }
                    "PRESS_ENTER" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) {
                            completed = false
                            notes += "Enter ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            completed = false
                            notes += blocked
                        } else if (svc.pressEnter()) {
                            notes += "Enter pressed."
                        } else {
                            completed = false
                            notes += "IME submit/Enter key available nahi mila. Screen par Send/Search/Go button ko READ_SCREEN se dhoondh kar TAP_ID ya CLICK_TEXT se dabao."
                        }
                    }
                    "TYPE_TEXT" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val blocked = svc?.screenAgentBlockReason()
                        if (svc == null) {
                            completed = false
                            notes += "Text type karne ke liye Android Settings mein KayaAi ki Accessibility service ON karo."
                        } else if (blocked != null) {
                            completed = false
                            notes += blocked
                        } else if (svc.typeText(action.payload)) {
                            notes += "Typed text."
                        } else {
                            completed = false
                            notes += "Koi safe focused input field nahi mila ya field sensitive hai. Pehle input field ko TAP_ID/CLICK_TEXT se focus karo, phir TYPE_TEXT karo."
                        }
                    }
                    "TORCH" -> {
                        val cmd = if (action.payload.equals("OFF", true)) "torch band karo" else "torch on karo"
                        val res = PhoneActionDispatcher.execute(context, cmd)
                        if (res.message.isNotBlank()) notes += res.message
                    }
                    "VOLUME" -> {
                        val cmd = when (action.payload.uppercase()) {
                            "DOWN" -> "volume kam karo"
                            "MUTE" -> "mute karo"
                            else -> "volume badhao"
                        }
                        val res = PhoneActionDispatcher.execute(context, cmd)
                        if (res.message.isNotBlank()) notes += res.message
                    }
                    "SETTINGS" -> {
                        val cmd = when (action.payload.uppercase()) {
                            "WIFI" -> "open wifi settings"
                            "BLUETOOTH" -> "open bluetooth settings"
                            "ALARMS" -> "show alarms"
                            "ACCESSIBILITY" -> "accessibility settings"
                            else -> "open settings"
                        }
                        val res = PhoneActionDispatcher.execute(context, cmd)
                        if (res.message.isNotBlank()) notes += res.message
                    }
                    "REMEMBER" -> {
                        val fact = action.payload.trim().take(400)
                        if (fact.length >= 3) {
                            val added = runCatching { MemoryStore(context).add(fact) }
                            notes += if (added.isSuccess) "Yaad rakh liya: $fact"
                            else "Memory save nahi hua: ${added.exceptionOrNull()?.message ?: "blocked"}"
                        }
                    }
                    "TODO" -> {
                        if (KayaTaskTodoState.applyPayload(context, action.payload)) {
                            notes += KayaTaskTodoState.summary()
                        } else {
                            notes += "Plan update valid nahi tha, isliye task plan update nahi hua."
                            completed = false
                        }
                    }
                    "FORGET" -> {
                        val query = action.payload.trim().take(300)
                        val matches = if (query.length >= 2) {
                            MemoryStore(context).all().filter { memory ->
                                memory.contains(query, ignoreCase = true) ||
                                    query.contains(memory, ignoreCase = true)
                            }
                        } else emptyList()
                        if (matches.isEmpty()) {
                            notes += "Memory mein is topic ka koi saved note nahi mila."
                        } else {
                            matches.forEach { MemoryStore(context).remove(it) }
                            notes += "Memory se hata diya: ${matches.size} note(s)."
                        }
                    }
                    "LEARN_SKILL" -> {
                        val name = action.payload.substringBefore("|").trim()
                        val instruction = action.payload.substringAfter("|", "").trim()
                        if (name.isNotBlank() && instruction.isNotBlank()) {
                            val savedName = LocalSkills.saveSkill(context, name, instruction)
                            notes += "Naya skill seekh liya: $savedName"
                        }
                    }
                }
            } catch (failure: Throwable) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                notes += "Action fail hua: ${failure.message?.take(160) ?: "unknown error"}"
                completed = false
            }
            // Let the app's UI settle before the next read/tap; avoids burning mission
            // cycles on intermediate screens during multi-step app navigation.
            if (action.type in setOf(
                    "TAP_ID", "CLICK_TEXT", "CLICK_DESCRIPTION", "CLICK_POINT", "VISION_TAP",
                    "SCROLL", "SWIPE", "TYPE_TEXT", "PRESS_ENTER", "GLOBAL_ACTION", "LONG_PRESS"
                )
            ) {
                kotlinx.coroutines.delay(420L)
            }
        }
        if (finishTask || KayaScreenTaskState.cancelled) {
            // Screen capture is session-scoped: release the consented projection
            // as soon as the task ends or is cancelled.
            runCatching { com.kayai.assistant.device.KayaScreenCapture.stop() }
        }
        if (finishTask) {
            KayaScreenTaskState.finish(completed && !KayaScreenTaskState.cancelled)
        } else if (!KayaScreenTaskState.cancelled) {
            // The bounded agent loop owns final completion; keep it Running between cycles.
            KayaScreenTaskState.verify(if (completed) "Step complete — checking next screen state" else "Step needs attention")
        }
        if (rejectedCount > 0) {
            notes += "Kuch steps request ke hisaab se safe/clear na hone ki wajah se nahi chalaye."
        }
        KayaScreenTaskState.persist(context)
        val finalSnapshot = KayaScreenTaskState.snapshot()
        com.kayai.assistant.device.KayaScreenAgentPolicy.record(
            context,
            finalSnapshot.task,
            finalSnapshot.status,
            finalSnapshot.step
        )
        return notes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /**
     * Screenshot + Gemini Vision fallback to locate and tap a control by label/description.
     * Returns null only when no screenshot or Gemini key is available so callers can show
     * the normal Accessibility error message.
     */
    private suspend fun tryVisionTap(
        context: Context,
        svc: com.kayai.assistant.KayAiAccessibilityService,
        target: String,
        finalActionConfirmed: Boolean,
        startedAt: Long,
    ): String? {
        val pkg = svc.currentPackageName
        if (com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitiveApp(pkg)) {
            return "Vision tap blocked on sensitive package."
        }
        val key = com.kayai.assistant.security.SecureSecretStore(context).get("gemini.api_key").orEmpty()
        val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.kayai.assistant.device.KayaScreenCapture.captureBestFrame(context)
        } ?: return null

        // Prefer private, on-device OCR for visible text. Only use cloud vision as a
        // fallback for icon-only/canvas controls when the user has configured a Gemini key.
        val localMatch = runCatching {
            KayaLocalScreenOcr.locate(jpeg, target)
        }.getOrNull()
        val match = localMatch ?: run {
            if (key.isBlank()) {
                return "Local OCR ko '$target' ka exact visible text nahi mila. Icon-only control ke liye Gemini Vision key configure karo."
            }
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    KayaVisionClient.locateElement(jpeg, target, key)
                }
            }.getOrElse {
                KayaActionMemoryStore.record(
                    context, "screen_ui", "vision_tap", false,
                    "Vision locate failed for '$target': ${it.message?.take(100)}",
                    app = pkg, durationMs = System.currentTimeMillis() - startedAt
                )
                return "Vision tap fail: ${it.message?.take(140)}"
            }
        }
        if (!match.found) {
            KayaActionMemoryStore.record(
                context, "screen_ui", "vision_tap", false,
                "Vision could not find '$target'",
                app = pkg, durationMs = System.currentTimeMillis() - startedAt
            )
            return "Screen dekh kar bhi '$target' control nahi mila."
        }
        val guardLabel = match.label.ifBlank { target }
        if (KayaTaskSafety.isFinalCommitLabel(guardLabel) && !finalActionConfirmed) {
            KayaScreenTaskState.requireConfirmation("Final step '${guardLabel.take(80)}' ke liye user confirmation chahiye.")
            return "Final payment/order/booking step '${guardLabel.take(80)}' blocked — user ki explicit confirmation chahiye."
        }
        val metrics = context.resources.displayMetrics
        val px = (match.normX * metrics.widthPixels).toInt().coerceIn(0, (metrics.widthPixels - 1).coerceAtLeast(0))
        val py = (match.normY * metrics.heightPixels).toInt().coerceIn(0, (metrics.heightPixels - 1).coerceAtLeast(0))
        val tapped = svc.tapAt(px, py)
        val msg = if (tapped) {
            "Vision tap OK at $px,$py: ${guardLabel.take(60)}"
        } else {
            "Vision ne '$guardLabel' ($px,$py) dhoonda par tap dispatch fail hua."
        }
        KayaActionMemoryStore.record(
            context, "screen_ui", "vision_tap", tapped, msg,
            app = pkg, durationMs = System.currentTimeMillis() - startedAt
        )
        return msg
    }

    /** Resolves the on-screen label a label-based tap will hit, for final-step safety checks. */
    private fun finalCommitLabelFor(action: KayAiActionCommand): String? {
        val raw = when (action.type) {
            "CLICK_TEXT", "CLICK_DESCRIPTION" -> action.payload
            "TAP_ID" -> {
                val id = Regex("\\d+").find(action.payload)?.value?.toIntOrNull()
                id?.let { com.kayai.assistant.KayAiAccessibilityService.instance?.elementLabel(it) }.orEmpty()
            }
            else -> return null
        }
        return raw.trim().takeIf { it.isNotBlank() && KayaTaskSafety.isFinalCommitLabel(it) }
    }

    /**
     * Model output is untrusted. A web snippet, memory, or prompt injection must
     * never be able to create a new device side effect that the user did not ask for.
     */
    private fun isAuthorizedByUser(action: KayAiActionCommand, request: String): Boolean {
        val q = request.lowercase(java.util.Locale.ROOT).trim()
        if (q.isBlank()) return false
        fun has(vararg words: String) = words.any { q.contains(it) }
        val taskIntent = hasTaskIntent(q)
        // During a multi-step screen task the model legitimately needs navigation actions
        // (tap/type/scroll/verify) even if the original request never used those words.
        val screenTaskRunning = runCatching { KayaScreenTaskState.snapshot().status == "Running" }.getOrDefault(false)
        return when (action.type) {
            // High-impact actions keep explicit intent checks.
            "SEND_WHATSAPP" -> has("whatsapp", "व्हाट्सएप", "वाट्सएप")
            "SEND_SMS" -> has("sms", "message", "msg", "text", "संदेश", "मैसेज")
            "CALL" -> has("call", "phone", "dial", "कॉल", "फोन", "फ़ोन")
            "REMEMBER" -> has("remember", "yaad rakh", "yaad kar", "save", "याद रख")
            "FORGET" -> has(
                "forget", "bhool", "bhul", "yaad se hata", "yaad se hatao", "remove memory",
                "delete memory", "clear memory", "mat yaad", "भूल", "याद से हटा", "याद से मिटा"
            )
            "LEARN_SKILL" -> has("learn", "skill", "sikhao", "seekh", "सीख", "कौशल")
            // A plan checklist is advisory metadata only; it has no device side effect.
            "TODO" -> true
            "CONFIRM_ACTION" -> has(
                "confirm", "book", "buy", "pay", "payment", "checkout", "order",
                "पक्का", "बुक", "पेमेंट", "ऑर्डर", "खरीद"
            )
            "SET_ALARM" -> has("alarm", "अलार्म", "wake", "uth", "उठ", "जगा", "baje", "बजे")
            "REMINDER" -> has("remind", "reminder", "yaad dila", "yaad dil", "याद दिला")
            "TORCH" -> has("torch", "flashlight", "टॉर्च", "roshni", "रोशनी")
            "VOLUME" -> has("volume", "sound", "awaz", "आवाज", "आवाज़", "mute", "unmute")
            "SETTINGS" -> has(
                "settings", "setting", "wifi", "wi-fi", "bluetooth", "accessibility",
                "सेटिंग", "वाईफाई", "ब्लूटूथ"
            )
            "YOUTUBE_PLAY" -> has(
                "youtube", "song", "video", "gaana", "gana", "music", "play", "bajao",
                "chalao", "suno", "गाना", "वीडियो", "संगीत", "बजाओ"
            )
            "OPEN_URL", "BROWSER_SEARCH" -> has(
                "open", "khol", "search", "browse", "browser", "website", "link", "google",
                "dhoond", "dhundo", "khoj", "खोल", "खोज", "ढूंढ", "वेबसाइट", "लिंक"
            ) || (action.type == "BROWSER_SEARCH" && (KayaSmartRouter.isWeatherQuery(q) || KayaWebSearch.shouldSearch(q)))
            "OPEN_APP" -> taskIntent || has(
                "open", "khol", "launch", "start", "app", "chalao", "chalu", "band",
                "खोल", "चालू", "बंद", "ऐप"
            ) || (KayaSmartRouter.isWeatherQuery(q) &&
                listOf("weather", "mausam").any { action.payload.contains(it, ignoreCase = true) })
            // Navigation / screen-interaction steps are part of completing any user task.
            else -> if (action.type in SCREEN_ACTION_TYPES) {
                taskIntent || screenTaskRunning ||
                    (action.type in setOf("READ_SCREEN", "CAPTURE_AND_ANALYZE") && KayaSmartRouter.isWeatherQuery(q)) ||
                    has(
                        "click", "tap", "press", "type", "scroll", "screen", "button", "back", "home",
                        "verify", "dekho", "dikhao", "screenshot", "क्लिक", "दबाओ", "स्क्रीन", "स्क्रॉल", "लिखो", "दिखाओ"
                    )
            } else false
        }
    }

    /** True when the user's message is asking Kaya to DO something rather than only chat/ask. */
    private fun hasTaskIntent(q: String): Boolean {
        val taskWords = listOf(
            "open", "launch", "start", "play", "set ", " call", "call ", "dial", "message", "send",
            "sms", "whatsapp", "search", "find ", "browse", "download", "install", "book", "order",
            "buy", "pay", "click", "tap ", "type ", "scroll", "torch", "volume", "alarm", "remind",
            "turn on", "turn off", "switch on", "switch off", "mute", "unmute", "camera", "photo",
            "record", "navigate", "khol", "chalao", "chalu", "band karo", "band kar", "bajao",
            "banao", "bana do", "bana de", "bana ", "kar do", "kar de", "lagao", "laga do",
            "bhejo", "bhej do", "dhoond", "dhundo", "khojo", "khoj ", "dikhao", "dikha do",
            "nikaal", "jalao", "bujhao", "badhao", "ghatao", "type kar", "likh do", "likhde",
            "खोल", "चालू", "बंद", "चलाओ", "बजाओ", "बनाओ", "बना दो", "कर दो", "लगाओ", "भेजो",
            "ढूंढ", "खोज", "दिखाओ", "निकाल", "जलाओ", "बुझाओ", "बढ़ाओ", "टाइप", "लिख दो"
        )
        return taskWords.any { q.contains(it) }
    }
}
