package com.kayai.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Gives Kaya optional, user-enabled screen awareness and safe on-screen actions.
 * - Never captures password fields.
 * - Only reads a compact on-demand snapshot when the user talks to Kaya.
 * - Always controlled by the user in Android Accessibility Settings & Kaya Settings.
 */
class KayAiAccessibilityService : AccessibilityService() {
    private val cursorHandler = Handler(Looper.getMainLooper())
    private var actionCursor: View? = null
    @Volatile var currentPackageName: String = ""
        private set
    @Volatile var currentClassName: String = ""
        private set

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.takeIf { it.isNotBlank() }?.let { currentPackageName = it }
            event.className?.toString()?.takeIf { it.isNotBlank() }?.let { currentClassName = it }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        cursorHandler.removeCallbacksAndMessages(null)
        actionCursor?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        actionCursor = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Captures a lightweight, privacy-safe summary of what is currently visible on screen.
     * Skips password inputs and caps output to avoid latency or bloated prompts.
     */
    fun captureScreenContext(maxChars: Int = 1_100): String {
        if (!screenAwarenessAllowed()) return ""
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString().orEmpty().ifBlank { currentPackageName }
        if (isSensitivePackage(pkg)) return "Open app is hidden for privacy."
        val appLabel = runCatching {
            if (pkg.isNotBlank()) {
                val info = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(info).toString()
            } else ""
        }.getOrDefault(pkg)

        val snippets = linkedSetOf<String>()
        val actions = linkedSetOf<String>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || (snippets.size >= 45 && actions.size >= 12)) return
            if (!node.isVisibleToUser) return
            if (node.isPassword) return // Never read sensitive password fields!

            val rawText = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val value = when {
                rawText.length in 2..140 -> rawText
                desc.length in 2..140 -> desc
                else -> ""
            }
            val clean = redactSensitive(value.replace(Regex("\\s+"), " ").trim())
            if (clean.isNotBlank()) {
                snippets += clean
                val isAction = node.isClickable || node.isEditable || node.className?.contains("Button", true) == true
                val lower = clean.lowercase()
                val looksAction = lower in setOf("play", "pause", "next", "subscribe", "search", "send", "ok", "allow", "cancel") ||
                    lower.contains("play", true) || lower.contains("watch", true) || lower.contains("open", true) ||
                    lower.contains("search", true) || lower.contains("send", true) || lower.contains("subscribe", true)
                if (actions.size < 12 && (isAction || looksAction) && clean.length <= 60) {
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    val point = if (!bounds.isEmpty) " @${bounds.centerX()},${bounds.centerY()}" else ""
                    actions += clean + point
                }
            }
            for (i in 0 until node.childCount) {
                if (snippets.size >= 45 && actions.size >= 12) break
                val child = node.getChild(i)
                walk(child, depth + 1)
            }
        }
        runCatching { walk(root, 0) }

        if (appLabel.isBlank() && snippets.isEmpty()) return ""
        return buildString {
            if (appLabel.isNotBlank()) appendLine("Open app: $appLabel ($pkg)")
            if (actions.isNotEmpty()) appendLine("Possible actions: ${actions.joinToString(" | ")}")
            if (snippets.isNotEmpty()) {
                append("Visible text: ")
                append(snippets.joinToString(" | "))
            }
        }.trim().take(maxChars)
    }

    /** Taps the first visible control whose text or content description matches. */
    fun clickByText(text: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = rootInActiveWindow ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val wanted = text.trim()
        if (wanted.isBlank()) return false
        val matches = root.findAccessibilityNodeInfosByText(wanted).orEmpty()
        val node = matches.firstOrNull { it.isVisibleToUser }
            ?: findVisibleNode(root) { candidate ->
                val value = listOf(
                    candidate.text?.toString().orEmpty(),
                    candidate.contentDescription?.toString().orEmpty()
                ).firstOrNull { it.isNotBlank() }.orEmpty()
                value.contains(wanted, ignoreCase = true)
            }
            ?: return false
        return clickNodeOrParent(node)
    }

    /** Clicks a visible content-description/icon label when text lookup is insufficient. */
    fun clickByDescription(description: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = rootInActiveWindow ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val wanted = description.trim()
        if (wanted.isBlank()) return false
        val node = findVisibleNode(root) {
            it.contentDescription?.toString()?.contains(wanted, ignoreCase = true) == true
        } ?: return false
        return clickNodeOrParent(node)
    }

    /** Coordinate fallback used only when Screen Agent is explicitly enabled. */
    fun tapAt(x: Int, y: Int): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        if (x !in 0 until w || y !in 0 until h) return false
        val root = rootInActiveWindow ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        showActionCursor(x, y)
        return runCatching {
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }.getOrDefault(false)
    }

    /**
     * Returns a compact semantic UI tree for planning. Passwords and sensitive
     * apps are excluded; each node is bounded and output is strictly capped.
     */
    fun captureUiSnapshot(maxChars: Int = 3_500): String {
        if (!screenAwarenessAllowed()) return ""
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString().orEmpty().ifBlank { currentPackageName }
        if (isSensitivePackage(pkg)) return "Open app is hidden for privacy."
        val rows = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 12 || rows.size >= 65 || !node.isVisibleToUser || node.isPassword) return
            val raw = (node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() })
                .replace(Regex("\\s+"), " ").trim()
            if (raw.isNotBlank()) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val safe = redactSensitive(raw).take(100)
                if (safe.isNotBlank()) {
                    rows += "${node.className?.toString()?.substringAfterLast('.') ?: "View"} | $safe | bounds=${bounds.flattenToString()} | clickable=${node.isClickable} | editable=${node.isEditable}"
                }
            }
            for (i in 0 until node.childCount) {
                if (rows.size >= 65) break
                walk(node.getChild(i), depth + 1)
            }
        }
        runCatching { walk(root, 0) }
        return rows.joinToString("\\n").take(maxChars)
    }

    /** Long-presses a validated point in the current non-sensitive app. */
    fun longPressAt(x: Int, y: Int, durationMs: Long = 650L): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        if (x !in 0 until w || y !in 0 until h) return false
        val root = rootInActiveWindow ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(500L, 1_800L))
        showActionCursor(x, y)
        return runCatching { dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null) }
            .getOrDefault(false)
    }

    /** Performs a bounded swipe gesture after checking app policy and screen bounds. */
    fun swipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Long = 320L): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        if (listOf(startX, endX).any { it !in 0 until w } || listOf(startY, endY).any { it !in 0 until h }) return false
        val root = rootInActiveWindow ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val path = Path().apply {
            moveTo(startX.toFloat(), startY.toFloat())
            lineTo(endX.toFloat(), endY.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 1_500L))
        showActionCursor(endX, endY)
        return runCatching { dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null) }
            .getOrDefault(false)
    }

    private fun findVisibleNode(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || found != null || depth > 16 || !node.isVisibleToUser) return
            if (!node.isPassword && predicate(node)) {
                found = node
                return
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return found
    }

    /** Taps the first clickable video result in YouTube search results (skipping tabs/chips). */
    fun clickFirstYouTubeVideo(): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if ("youtube" !in pkg.lowercase()) return false
        val screenH = resources.displayMetrics.heightPixels
        val candidates = mutableListOf<AccessibilityNodeInfo>()

        fun collect(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || candidates.size >= 25) return
            if (!node.isVisibleToUser) return
            val desc = (node.contentDescription?.toString().orEmpty() + " " + node.text?.toString().orEmpty()).trim()
            val lower = desc.lowercase()
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val looksLikeVideo = bounds.width() > resources.displayMetrics.widthPixels * 0.45 &&
                bounds.height() > 140 &&
                bounds.top > (screenH * 0.14f).toInt() &&
                bounds.bottom < (screenH * 0.90f).toInt() &&
                (desc.contains("minute", true) || desc.contains("second", true) ||
                    desc.contains("views", true) || desc.contains("ago", true) ||
                    desc.contains("play", true) || desc.contains("मिनट", true) ||
                    desc.contains("व्यू", true) || node.isClickable) &&
                !listOf("search", "voice search", "navigate up", "more options", "filters", "subscribe").any { it == lower.trim() }
            if (looksLikeVideo && desc.length >= 12) {
                candidates += node
            }
            for (i in 0 until node.childCount) collect(node.getChild(i), depth + 1)
        }
        runCatching { collect(root, 0) }
        val first = candidates.minByOrNull { n ->
            val r = Rect(); n.getBoundsInScreen(r); r.top
        } ?: return false
        return clickNodeOrParent(first)
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        var hops = 0
        while (target != null && !target.isClickable && hops < 8) {
            target = target.parent
            hops++
        }
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            return true
        }
        // Fallback: tap center of node bounds with a quick gesture.
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty) return false
        showActionCursor(bounds.centerX(), bounds.centerY())
        val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        return runCatching {
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }.getOrDefault(false)
    }

    /** Smoothly scrolls the active screen down or up. */
    fun scrollScreen(down: Boolean): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val startY = if (down) h * 0.72f else h * 0.28f
        val endY = if (down) h * 0.25f else h * 0.75f
        val path = Path().apply {
            moveTo(w * 0.5f, startY)
            lineTo(w * 0.5f, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        return runCatching {
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }.getOrDefault(false)
    }

    fun pressEnter(): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (field.isPassword) return false

        // ACTION_IME_ENTER is an AccessibilityAction (API 30+), not an integer
        // constant on AccessibilityNodeInfo. Never substitute a field click for
        // Enter: that can reopen the keyboard without submitting the user's form.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        val imeEnter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER
        if (field.actionList.none { it.id == imeEnter.id }) return false
        return field.performAction(imeEnter.id, Bundle())
    }

    fun typeText(text: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val label = (field.text?.toString().orEmpty() + " " + field.contentDescription?.toString().orEmpty())
        val sharedSensitive = com.kayai.assistant.ai.KayaTaskSafety.isSensitiveFieldLabel(label)
        if (field.isPassword || sharedSensitive || looksSensitive(text) || isSensitivePackage(rootInActiveWindow?.packageName?.toString().orEmpty())) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun typeIntoTarget(targetLabel: String, text: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = rootInActiveWindow ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val target = targetLabel.trim().lowercase()
        val commentNode = findVisibleNode(root) { node ->
            val label = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).lowercase()
            val matchesLabel = target.isBlank() || label.contains(target) || (
                target.contains("comment") && ("comment" in label || "add a comment" in label || "टिप्पणी" in label || "reply" in label)
            )
            (node.isEditable || node.isClickable) && matchesLabel
        } ?: return false
        val bounds = Rect()
        commentNode.getBoundsInScreen(bounds)
        if (!commentNode.isPassword && commentNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            // Give the app one frame to open/focus the comment editor.
            Thread.sleep(350)
            val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (field != null && !field.isPassword) {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
                val wrote = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (wrote) runCatching { field.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                return wrote
            }
        }
        return false
    }

    private fun showActionCursor(x: Int, y: Int) {
        if (!android.provider.Settings.canDrawOverlays(this)) return
        cursorHandler.post {
            val wm = getSystemService(WindowManager::class.java) ?: return@post
            actionCursor?.let { runCatching { wm.removeView(it) } }
            val size = (28 * resources.displayMetrics.density).toInt().coerceIn(24, 44)
            val cursor = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(190, 111, 231, 255))
                    setStroke((2 * resources.displayMetrics.density).toInt(), Color.WHITE)
                }
                contentDescription = "Kaya is interacting here"
            }
            val params = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                android.graphics.PixelFormat.TRANSLUCENT,
            ).apply {
                this.x = x - size / 2
                this.y = y - size / 2
            }
            runCatching { wm.addView(cursor, params); actionCursor = cursor }
            cursorHandler.removeCallbacksAndMessages(null)
            cursorHandler.postDelayed({
                actionCursor?.let { runCatching { wm.removeView(it) } }
                actionCursor = null
            }, 1_000L)
        }
    }

    fun isScreenAgentReady(): Boolean =
        screenAwarenessAllowed() && automationAllowed()

    private fun screenAwarenessAllowed(): Boolean =
        getSharedPreferences(SCREEN_AWARE_PREFS, MODE_PRIVATE)
            .getBoolean(KEY_SCREEN_AWARE, false)

    /**
     * Screen automation is opt-in twice: the global switch and the active app's
     * allowlist entry. Unknown packages and sensitive apps fail closed.
     */
    private fun automationAllowed(): Boolean {
        if (!getSharedPreferences(SCREEN_AWARE_PREFS, MODE_PRIVATE)
                .getBoolean(KEY_SCREEN_AGENT, false)
        ) return false
        val packageName = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (packageName.isBlank()) return false
        return com.kayai.assistant.device.KayaScreenAgentPolicy.isAllowed(this, packageName)
    }

    private fun isSensitivePackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return listOf("bank", "pay", "wallet", "upi", "otp", "password", "authenticator").any { it in lower }
    }

    private fun looksSensitive(value: String): Boolean =
        Regex("""\b(?:\d[ -]?){4,}\b""").containsMatchIn(value) ||
            listOf("otp", "pin", "password", "cvv", "passcode", "पासवर्ड", "ओटीपी", "पिन").any {
                value.contains(it, ignoreCase = true)
            }

    private fun redactSensitive(value: String): String =
        value.replace(Regex("""\b(?:\d[ -]?){4,}\b"""), "[number hidden]")
            .replace(Regex("""\b(?:otp|one[- ]time password|cvv|pin|password)\b""", RegexOption.IGNORE_CASE), "[secret hidden]")

    companion object {
        @Volatile var instance: KayAiAccessibilityService? = null
        const val SCREEN_AWARE_PREFS = "kayai_overlay_prefs"
        const val KEY_SCREEN_AWARE = "screen_awareness_enabled"
        const val KEY_SCREEN_AGENT = "screen_agent_enabled"
    }
}
