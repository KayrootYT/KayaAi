package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.PhoneActionDispatcher
import com.kayai.assistant.PhoneControl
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

object KayAiActionEngine {
    private val directive = Regex(
        """\[\[KAYA_ACTION:([A-Z_]+):([^\]\r\n]{1,400})\]\]""",
        RegexOption.IGNORE_CASE
    )
    private val directiveLike = Regex("""\[\[KAYA_ACTION:[^\]\r\n]{0,420}\]\]""", RegexOption.IGNORE_CASE)

    fun instructions(): String = """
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
        - Verify the expected text is visible: [[KAYA_ACTION:VERIFY_TEXT:Search results]]
        - Analyze one live shared screen frame: [[KAYA_ACTION:CAPTURE_AND_ANALYZE:Find the Search button and give exact screen text]]
        - Scroll current screen: [[KAYA_ACTION:SCROLL:DOWN]] or [[KAYA_ACTION:SCROLL:UP]]
        - Android navigation: [[KAYA_ACTION:GLOBAL_ACTION:BACK]], [HOME], [RECENTS], [NOTIFICATIONS]
        - Press Enter/Submit in focused field: [[KAYA_ACTION:PRESS_ENTER:submit]]
        - Type text into focused input field on screen: [[KAYA_ACTION:TYPE_TEXT:Hello]]
        - Flashlight: [[KAYA_ACTION:TORCH:ON]] or [[KAYA_ACTION:TORCH:OFF]]
        - Volume: [[KAYA_ACTION:VOLUME:UP]], [[KAYA_ACTION:VOLUME:DOWN]], or [[KAYA_ACTION:VOLUME:MUTE]]
        - Settings screen: [[KAYA_ACTION:SETTINGS:WIFI]] (WIFI, BLUETOOTH, GENERAL, ALARMS, ACCESSIBILITY)
        - Save a lasting fact about the user to Memory: [[KAYA_ACTION:REMEMBER:User's name is Aman]]
        - Save a new reusable skill when user teaches one: [[KAYA_ACTION:LEARN_SKILL:morning brief|Aaj ke reminders aur notes batao]]
        Rules:
        - Emit action tags at the END of your reply; never mention or explain the tags to the user.
        - Never pretend an action succeeded if you did not emit the matching tag.
        - For SEND_WHATSAPP / SEND_SMS / CALL, briefly confirm in natural speech that you are opening or asking confirmation before sending.
        - Save only genuinely useful, lasting facts with REMEMBER; do not save transient chat noise or secrets/passwords.
    """.trimIndent()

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
    ): List<String> {
        if (actions.isEmpty()) return emptyList()
        val notes = mutableListOf<String>()
        KayaScreenTaskState.start(userRequest, actions.size)
        KayaScreenTaskState.persist(context)
        var completed = true
        for ((index, action) in actions.withIndex()) {
            KayaScreenTaskState.awaitIfPaused()
            if (KayaScreenTaskState.cancelled) {
                notes += "Screen task user ne stop kar diya."
                break
            }
            KayaScreenTaskState.update(index + 1, actions.size, "${action.type}: ${action.payload.take(90)}")
            KayaScreenTaskState.persist(context)
            com.kayai.assistant.device.KayaScreenAgentPolicy.record(context, userRequest, "Running", "${index + 1}/${actions.size}: ${action.type}")
            if (!isAuthorizedByUser(action, userRequest)) {
                notes += "Maine is action ko nahi chalaya, kyunki user request mein iska clear instruction nahi tha."
                completed = false
                continue
            }
            try {
                when (action.type) {
                    "OPEN_APP" -> {
                        val res = PhoneActionDispatcher.execute(context, "open ${action.payload}")
                        if (res.message.isNotBlank()) notes += res.message
                    }
                    "OPEN_URL", "BROWSER_SEARCH" -> {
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
                            val msg = PhoneControl.run(context, "whatsapp bhejo $name ko $message")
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
                    "CLICK_TEXT" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val firstTap = svc?.clickByText(action.payload) == true
                        val tapped = if (!firstTap && svc != null && svc.isScreenAgentReady()) {
                            // One bounded retry only when dispatch itself failed (never double-tap a successful dispatch).
                            kotlinx.coroutines.delay(300L)
                            svc.clickByText(action.payload)
                        } else firstTap
                        if (tapped) {
                            notes += if (firstTap) "Tapped: ${action.payload}" else "Tapped after one recovery retry: ${action.payload}"
                        } else if (svc == null) {
                            notes += "Screen tap ke liye Accessibility ON karo."
                        } else if (!svc.isScreenAgentReady()) {
                            notes += "Screen Agent OFF hai. Settings > Voice & Assistant mein Screen Agent actions ON karo."
                        } else {
                            notes += "Screen par '${action.payload}' control nahi mila."
                        }
                    }
                    "CLICK_DESCRIPTION" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        if (svc == null) notes += "Screen tap ke liye Accessibility ON karo."
                        else if (!svc.isScreenAgentReady()) notes += "Screen Agent OFF hai. Settings mein ise ON karo."
                        else if (svc.clickByDescription(action.payload)) notes += "Icon tapped: ${action.payload}"
                        else notes += "Screen par '${action.payload}' icon nahi mila."
                    }
                    "CLICK_POINT" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val metrics = context.resources.displayMetrics
                        val point = KayaFinalSafety.normalizeCoordinate(action.payload, metrics.widthPixels, metrics.heightPixels)
                        if (point == null) {
                            notes += "Invalid screen coordinate."
                        } else if (svc == null) {
                            notes += "Screen tap ke liye Accessibility ON karo."
                        } else if (!svc.isScreenAgentReady()) {
                            notes += "Screen Agent OFF hai. Settings mein ise ON karo."
                        } else if (svc.tapAt(point.first, point.second)) {
                            notes += "Screen point tapped."
                        } else {
                            notes += "Screen point tap nahi ho paya."
                        }
                    }
                    "SCROLL" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        if (svc == null) {
                            notes += "Scroll ke liye Accessibility ON karo."
                        } else if (!svc.isScreenAgentReady()) {
                            notes += "Screen Agent OFF hai. Settings mein ise ON karo."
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
                        val parts = action.payload.split(",").map { it.trim().toIntOrNull() }
                        val ok = parts.size >= 2 && parts[0] != null && parts[1] != null &&
                            svc?.longPressAt(parts[0]!!, parts[1]!!) == true
                        if (ok) notes += "Long press gesture dispatched."
                        else { completed = false; notes += "Long press nahi hua; coordinates, Accessibility aur app allowlist check karo." }
                    }
                    "SWIPE" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        val parts = action.payload.split(",").map { it.trim().toLongOrNull() }
                        val ok = parts.size in 4..5 && parts.take(4).all { it != null } &&
                            svc?.swipe(parts[0]!!.toInt(), parts[1]!!.toInt(), parts[2]!!.toInt(), parts[3]!!.toInt(), parts.getOrNull(4) ?: 320L) == true
                        if (ok) notes += "Swipe gesture dispatched."
                        else { completed = false; notes += "Swipe nahi hua; valid in-screen coordinates aur app allowlist check karo." }
                    }
                    "WAIT" -> {
                        val ms = action.payload.filter(Char::isDigit).take(6).toLongOrNull()
                            ?.coerceIn(100L, 10_000L) ?: 1000L
                        kotlinx.coroutines.delay(ms)
                        KayaScreenTaskState.verify("Waited ${ms}ms")
                        notes += "Waited ${ms}ms for screen update."
                    }
                    "CAPTURE_AND_ANALYZE" -> {
                        val pkg = com.kayai.assistant.KayAiAccessibilityService.instance?.currentPackageName.orEmpty()
                        if (KayaTaskSafety.isSensitiveFieldLabel(pkg) || KayaTaskSafety.classify(pkg) == KayaTaskSafety.Risk.CONFIRMATION_REQUIRED) {
                            notes += "Screen capture blocked on sensitive package."
                            continue
                        }
                        val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.kayai.assistant.device.KayaScreenCapture.captureFrame(context)
                        }
                        if (jpeg == null) {
                            completed = false
                            notes += "Live screen frame नहीं मिला; पहले screen sharing allow करो."
                        } else {
                            val key = com.kayai.assistant.security.SecureSecretStore(context).get("gemini.api_key")
                            if (key.isNullOrBlank()) {
                                completed = false
                                notes += "Vision ke liye Gemini API key saved नहीं है."
                            } else {
                                runCatching {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.kayai.assistant.ai.KayaVisionClient.analyzeImage(jpeg, action.payload, key)
                                    }
                                }.onSuccess {
                                    KayaScreenTaskState.verify(it.take(220))
                                    notes += it.take(220)
                                }.onFailure {
                                    completed = false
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
                        notes += if (svc != null && svc.performGlobalAction(actionCode)) "Global action ${action.payload} executed." else "Global action nahi hua."
                    }
                    "PRESS_ENTER" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        notes += if (svc?.pressEnter() == true) "Enter pressed." else "Focused field/action submit nahi mila."
                    }
                    "TYPE_TEXT" -> {
                        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
                        if (svc != null && svc.typeText(action.payload)) {
                            notes += "Typed text."
                        } else if (svc == null) {
                            notes += "Text type karne ke liye Accessibility ON karo."
                        } else if (!svc.isScreenAgentReady()) {
                            notes += "Screen Agent OFF hai. Settings mein ise ON karo."
                        } else {
                            notes += "Koi safe focused input field nahi mila."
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
                            MemoryStore(context).add(fact)
                            notes += "Yaad rakh liya: $fact"
                        }
                    }
                    "LEARN_SKILL" -> {
                        val name = action.payload.substringBefore("|").trim()
                        val instruction = action.payload.substringAfter("|", "").trim()
                        if (name.isNotBlank() && instruction.isNotBlank()) {
                            LocalSkills.saveSkill(context, name, instruction)
                            notes += "Naya skill seekh liya: $name"
                        }
                    }
                }
            } catch (failure: Throwable) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                notes += "Action fail hua: ${failure.message?.take(160) ?: "unknown error"}"
                completed = false
            }
        }
        if (finishTask) {
            KayaScreenTaskState.finish(completed && !KayaScreenTaskState.cancelled)
        } else if (!KayaScreenTaskState.cancelled) {
            // The bounded agent loop owns final completion; keep it Running between cycles.
            KayaScreenTaskState.verify(if (completed) "Step complete — checking next screen state" else "Step needs attention")
        }
        KayaScreenTaskState.persist(context)
        val finalSnapshot = KayaScreenTaskState.snapshot()
        com.kayai.assistant.device.KayaScreenAgentPolicy.record(
            context,
            finalSnapshot.task,
            finalSnapshot.status,
            finalSnapshot.step
        )
        return notes
    }

    /**
     * Model output is untrusted. A web snippet, memory, or prompt injection must
     * never be able to create a new device side effect that the user did not ask for.
     */
    private fun isAuthorizedByUser(action: KayAiActionCommand, request: String): Boolean {
        val q = request.lowercase().trim()
        if (q.isBlank()) return false
        fun has(vararg words: String) = words.any { it in q }
        return when (action.type) {
            "OPEN_APP" -> has("open", "khol", "launch", "start", "app")
            "OPEN_URL", "BROWSER_SEARCH" -> has("open", "search", "browse", "browser", "kholo", "खोलो", "खोज")
            "SET_ALARM" -> has("alarm", "अलार्म", "wake", "uth")
            "REMINDER" -> has("remind", "reminder", "याद दिला")
            "CALL" -> has("call", "phone", "dial", "कॉल", "फोन")
            "SEND_WHATSAPP" -> has("whatsapp")
            "SEND_SMS" -> has("sms", "message", "संदेश")
            "YOUTUBE_PLAY" -> has("youtube", "song", "video", "gaana", "गाना")
            "CLICK_TEXT" -> has("click", "tap", "press", "button", "दबाओ", "क्लिक")
            "CLICK_DESCRIPTION" -> has("click", "tap", "press", "icon", "दबाओ", "क्लिक")
            "CLICK_POINT" -> has("click", "tap", "point", "coordinate", "दबाओ", "क्लिक")
            "SCROLL" -> has("scroll", "स्क्रॉल", "ऊपर", "नीचे")
            "TYPE_TEXT" -> has("type", "write", "enter", "likho", "लिखो", "टाइप")
            "GLOBAL_ACTION" -> has("back", "home", "recent", "notification", "वापस", "होम")
            "PRESS_ENTER" -> has("enter", "submit", "search", "send", "खोज", "भेज")
            "CONFIRM_ACTION" -> has("confirm", "book", "buy", "pay", "payment", "checkout", "order", "पक्का", "बुक", "पेमेंट")
            "WAIT" -> has("wait", "ruko", "रुको", "loading", "load")
            "VERIFY_TEXT" -> has("verify", "check", "ensure", "check karo", "verify karo", "सत्यापित")
            "CAPTURE_AND_ANALYZE" -> has("see", "dekh", "look", "analyze", "screen", "स्क्रीन")
            "TORCH" -> has("torch", "flashlight", "टॉर्च")
            "VOLUME" -> has("volume", "sound", "awaz", "आवाज", "mute")
            "SETTINGS" -> has("settings", "setting", "wifi", "bluetooth", "accessibility", "सेटिंग")
            "REMEMBER" -> has("remember", "yaad rakh", "याद रख")
            "LEARN_SKILL" -> has("learn", "skill", "sikhao", "सीख")
            else -> false
        }
    }
}
