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
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Gives Kaya optional, user-enabled screen awareness and safe on-screen actions.
 * - Never captures password fields.
 * - Only reads a compact on-demand snapshot when the user talks to Kaya.
 * - Always controlled by the user in Android Accessibility Settings & Kaya Settings.
 */
class KayAiAccessibilityService : AccessibilityService() {
    /** A single visible screen control/text with a stable id valid only for the last read snapshot. */
    data class ScreenElement(
        val id: Int,
        val packageName: String,
        val text: String,
        val description: String,
        val className: String,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        fun labelPreview(): String = (text.ifBlank { description }).take(70)
    }

    private val cursorHandler = Handler(Looper.getMainLooper())
    private var actionCursor: View? = null
    @Volatile private var screenElements: List<ScreenElement> = emptyList()
    @Volatile private var screenGeneration: Int = 0
    @Volatile private var screenStale: Boolean = true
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
            val pkg = event.packageName?.toString().orEmpty()
            // Maya's service ignores IME/own/system windows; also skip by window type so a
            // keyboard opening never invalidates the agent's current screen element ids.
            val imeWindow = runCatching {
                val windowId = event.windowId
                windowId >= 0 && windows?.any {
                    it.id == windowId && it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                } == true
            }.getOrDefault(false)
            val ignored = imeWindow || pkg.isBlank() || pkg == packageName ||
                pkg == "com.android.systemui" || pkg.contains("inputmethod", ignoreCase = true) ||
                pkg.endsWith(".ime", ignoreCase = true)
            if (!ignored) {
                currentPackageName = pkg
                event.className?.toString()?.takeIf { it.isNotBlank() }?.let { currentClassName = it }
                // Any real window change invalidates old element ids; the agent must re-read.
                if (!screenStale) {
                    screenStale = true
                    screenElements = emptyList()
                }
            }
        }
    }

    /**
     * Reads the current screen as a numbered element list. Each element gets a `#N` handle
     * that [tapElement] resolves; handles go stale as soon as the window changes, exactly
     * like Maya's read_screen_elements / tap_element(id=N) protocol. Password fields are skipped.
     */
    fun readScreenElements(maxChars: Int = 1400): String {
        if (!screenAwarenessAllowed()) return "Screen awareness OFF hai."
        val root = rootInActiveWindow ?: return "Current screen read nahi ho paya."
        val pkg = root.packageName?.toString().orEmpty().ifBlank { currentPackageName }
        if (pkg.isBlank() || isSensitivePackage(pkg)) return "Screen hidden for privacy."
        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)

        val collected = mutableListOf<ScreenElement>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || collected.size >= 48) return
            if (!node.isVisibleToUser) return
            if (node.isPassword) return // never expose password fields
            val bounds = Rect()
            runCatching { node.getBoundsInScreen(bounds) }
            val hasArea = bounds.width() > 0 && bounds.height() > 0
            val rawText = node.text?.toString().orEmpty().replace(Regex("\\s+"), " ").trim()
            val rawDesc = node.contentDescription?.toString().orEmpty().replace(Regex("\\s+"), " ").trim()
            val label = redactSensitive(rawText.ifBlank { rawDesc })
            val isClickable = node.isClickable || node.isEditable ||
                node.className?.toString()?.contains("Button", ignoreCase = true) == true
            val interesting = hasArea && (label.length in 1..120 || node.isEditable)
            if (interesting && label.length <= 120) {
                collected += ScreenElement(
                    id = collected.size + 1,
                    packageName = pkg,
                    text = redactSensitive(rawText.take(120)),
                    description = redactSensitive(rawDesc.take(120)),
                    className = node.className?.toString().orEmpty(),
                    clickable = isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                )
            }
            for (i in 0 until node.childCount) {
                if (collected.size >= 48) break
                walk(node.getChild(i), depth + 1)
            }
        }
        runCatching { walk(root, 0) }
        screenElements = collected
        screenGeneration++
        screenStale = false
        if (collected.isEmpty()) {
            return "Screen#$screenGeneration Open app: $appLabel ($pkg)\nKoi labelled element nahi mila; CAPTURE_AND_ANALYZE use karo."
        }
        val lines = mutableListOf("Screen#$screenGeneration Open app: $appLabel ($pkg)")
        var used = lines[0].length
        for (el in collected) {
            val type = when {
                el.editable -> "input"
                el.clickable -> "button"
                el.scrollable -> "scroll"
                else -> "text"
            }
            val tapTag = if (el.clickable || el.editable) " [tap]" else ""
            val label = if (el.text.isNotBlank()) "\"${el.text.take(70)}\"" else "(icon) \"${el.description.take(70)}\""
            val cx = (el.left + el.right) / 2
            val cy = (el.top + el.bottom) / 2
            val line = "#${el.id} [$type]$tapTag $label @$cx,$cy"
            if (used + line.length + 1 > maxChars && lines.size > 1) break
            lines += line
            used += line.length + 1
        }
        return lines.joinToString("\n")
    }

    /**
     * Taps the element with the given `#id` from the most recent [readScreenElements] call.
     * Refuses stale ids instead of guessing a wrong control.
     */
    fun tapElement(id: Int): String {
        if (!screenAwarenessAllowed() || !automationAllowed()) return "Screen Agent OFF hai."
        val element = screenElements.firstOrNull { it.id == id }
            ?: return "Element #$id nahi mila. Pehle READ_SCREEN karo."
        if (screenStale) return "Screen badal gayi; #$id purana ho gaya. Naya READ_SCREEN karo."
        val root = rootInActiveWindow ?: return "Current screen read nahi hua."
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return "Sensitive app par tap blocked hai."
        val wantedBounds = Rect(element.left, element.top, element.right, element.bottom)
        val node = runCatching {
            findVisibleNode(root) { n ->
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r != wantedBounds) return@findVisibleNode false
                val label = (n.text?.toString().orEmpty().trim() + " " + n.contentDescription?.toString().orEmpty().trim())
                (element.text.isBlank() && element.description.isBlank()) ||
                    label.contains(element.text.take(40), ignoreCase = true) ||
                    (element.description.isNotBlank() && label.contains(element.description.take(40), ignoreCase = true))
            }
        }.getOrNull()
        if (node != null && clickNodeOrParent(node)) {
            return "Tapped #$id: ${element.labelPreview()}"
        }
        val cx = (element.left + element.right) / 2
        val cy = (element.top + element.bottom) / 2
        return if (tapAt(cx, cy)) "Tapped #$id at $cx,$cy: ${element.labelPreview()}"
        else "Tap #$id fail hua."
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
        return rows.joinToString("\n").take(maxChars)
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

    private fun isYouTubePkg(pkg: String): Boolean =
        pkg == "com.google.android.youtube" ||
            pkg == "com.google.android.apps.youtube.music" ||
            pkg.contains("youtube", ignoreCase = true)

    private fun youtubeRoot(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (!isYouTubePkg(pkg) || isSensitivePackage(pkg)) return null
        return root
    }

    /** True when YouTube (or YouTube Music) currently owns the active screen. */
    fun isYouTubeForeground(): Boolean {
        val pkg = rootInActiveWindow?.packageName?.toString().orEmpty().ifBlank { currentPackageName }
        return isYouTubePkg(pkg) && !isSensitivePackage(pkg)
    }

    /**
     * Reads the visible YouTube player controls to decide whether playback has actually started.
     * Checks for a paused/play button label, seek bar, or player time counter.
     */
    fun isYouTubePlaying(): Boolean {
        val root = youtubeRoot() ?: return false
        var playing = false
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || playing || depth > 14 || !node.isVisibleToUser) return
            val desc = (node.contentDescription?.toString().orEmpty() + " " + node.text?.toString().orEmpty())
                .replace(Regex("\\s+"), " ").trim().lowercase()
            val cls = node.className?.toString().orEmpty().lowercase()
            val looksPlaying = desc.contains("pause video") ||
                desc == "pause" || desc.startsWith("pause ") ||
                desc.contains("seek bar") || desc.contains("progress bar") ||
                cls.contains("seekbar") ||
                Regex("\\d{1,2}:\\d{2}\\s*/\\s*\\d{1,2}:\\d{2}").containsMatchIn(desc) ||
                (desc.contains("remaining") && desc.any { it.isDigit() })
            if (looksPlaying) {
                playing = true
                return
            }
            for (i in 0 until node.childCount) {
                if (playing) break
                walk(node.getChild(i), depth + 1)
            }
        }
        runCatching { walk(root, 0) }
        return playing
    }

    /**
     * True once the watch/Shorts player surface is visible (even while buffering or paused),
     * so the search loop does not mistake "related videos" for search results and tap them.
     */
    fun isYouTubePlayerVisible(): Boolean {
        val root = youtubeRoot() ?: return false
        var visible = false
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || visible || depth > 14 || !node.isVisibleToUser) return
            val desc = (node.contentDescription?.toString().orEmpty() + " " + node.text?.toString().orEmpty())
                .replace(Regex("\\s+"), " ").trim().lowercase()
            val cls = node.className?.toString().orEmpty().lowercase()
            val isPlayer = desc.contains("pause video") || desc.contains("play video") ||
                desc == "pause" ||
                desc.contains("seek bar") || desc.contains("video paused") ||
                desc.contains("remaining") || cls.contains("seekbar") ||
                Regex("\\d{1,2}:\\d{2}\\s*/\\s*\\d{1,2}:\\d{2}").containsMatchIn(desc) ||
                desc.contains("subscribe") && desc.contains("views")
            if (isPlayer) {
                visible = true
                return
            }
            for (i in 0 until node.childCount) {
                if (visible) break
                walk(node.getChild(i), depth + 1)
            }
        }
        runCatching { walk(root, 0) }
        return visible
    }

    /** On a paused watch screen, taps the play button so the song actually starts. */
    fun tapYouTubePlayIfPaused(): Boolean {
        val root = youtubeRoot() ?: return false
        if (isYouTubePlaying()) return true
        val playNode = findVisibleNode(root) { node ->
            val label = (node.contentDescription?.toString().orEmpty() + " " + node.text?.toString().orEmpty())
                .replace(Regex("\\s+"), " ").trim().lowercase()
            label == "play video" || label == "play" || label == "resume" || label == "resume video"
        } ?: return false
        return clickNodeOrParent(playNode)
    }

    private data class YouTubeCandidate(
        val node: AccessibilityNodeInfo,
        val top: Int,
        val height: Int,
    )

    private fun youtubeResultCandidates(): List<YouTubeCandidate> {
        val root = youtubeRoot() ?: return emptyList()
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val found = mutableListOf<YouTubeCandidate>()
        val excluded = setOf(
            "search", "voice search", "search youtube", "filters", "filter", "home", "shorts",
            "subscriptions", "you", "create", "menu", "more options", "back", "navigate up",
            "notifications", "cast", "account", "sign in", "allow", "cancel", "skip ad",
            "play", "pause", "next", "previous", "shuffle", "repeat"
        )
        fun boundsOf(node: AccessibilityNodeInfo): Rect = Rect().also { node.getBoundsInScreen(it) }

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 16 || found.size >= 40) return
            if (!node.isVisibleToUser || node.isPassword) return
            val text = node.text?.toString().orEmpty().trim()
            val descText = node.contentDescription?.toString().orEmpty().trim()
            val combined = (descText + " " + text).replace(Regex("\\s+"), " ").trim()
            if (combined.length in 8..300) {
                val lower = combined.lowercase()
                val nodeBounds = boundsOf(node)
                var clickable: AccessibilityNodeInfo? = node
                var hops = 0
                while (clickable != null && !clickable.isClickable && hops < 8) {
                    clickable = clickable.parent
                    hops++
                }
                val cardBounds = if (clickable != null) boundsOf(clickable) else nodeBounds
                val isNavOrChrome = excluded.any { lower == it || lower.startsWith("$it ") } &&
                    !lower.contains("views") && !lower.contains("ago") && !Regex("\\d+:\\d+").containsMatchIn(lower)
                val looksAd = lower.contains("sponsored") || lower.startsWith("ad ")
                val looksLikeVideoMeta = Regex("\\b(views?|subscribers?|ago|minutes?|seconds?|mins?)\\b").containsMatchIn(lower) ||
                    Regex("\\d+:\\d{2}").containsMatchIn(lower)
                val hasClickableCard = clickable != null &&
                    cardBounds.width() > screenW * 0.55f &&
                    cardBounds.height() in (screenH * 45 / 1000)..(screenH * 42 / 100) &&
                    cardBounds.top > (screenH * 0.13f).toInt() &&
                    cardBounds.bottom < (screenH * 0.94f).toInt()
                val hasTitleShape = combined.length >= 12 && !isNavOrChrome && !looksAd
                if (hasTitleShape && (looksLikeVideoMeta || hasClickableCard)) {
                    found += YouTubeCandidate(node, cardBounds.top, cardBounds.height())
                }
            }
            for (i in 0 until node.childCount) {
                if (found.size >= 40) break
                walk(node.getChild(i), depth + 1)
            }
        }
        runCatching { walk(root, 0) }
        // Keep the topmost distinct cards; one result row may expose several text nodes.
        return found
            .sortedWith(compareBy<YouTubeCandidate> { it.top }.thenByDescending { it.height })
            .fold(mutableListOf<YouTubeCandidate>()) { acc, item ->
                if (acc.none { kotlin.math.abs(it.top - item.top) < 24 }) acc += item
                acc
            }
    }

    /** True when at least one top-of-results video card is visible right now. */
    fun hasYouTubeResults(): Boolean = youtubeResultCandidates().isNotEmpty()

    /**
     * Picks a result from the observed YouTube search list and taps it. Index selects the
     * topmost (0), next distinct row (1), etc. Uses node action then gesture fallback.
     */
    fun clickYouTubeResult(index: Int = 0): Boolean {
        if (!isYouTubeForeground()) return false
        val candidates = youtubeResultCandidates()
        val candidate = candidates.getOrNull(index) ?: return false
        return clickNodeOrParent(candidate.node)
    }

    /** Opens YouTube's search field from the home/browse screen. */
    fun openYouTubeSearch(): Boolean {
        val root = youtubeRoot() ?: return false
        val node = findVisibleNode(root) { candidate ->
            val label = (candidate.contentDescription?.toString().orEmpty() + " " +
                candidate.text?.toString().orEmpty()).trim().lowercase()
            if (label.contains("voice search") || label.contains("voice-search")) return@findVisibleNode false
            (label == "search" || label == "search youtube" || label == "search youtube videos" ||
                label.startsWith("search ")) && candidate.isClickable
        } ?: return false
        return clickNodeOrParent(node)
    }

    /** Types the query into the currently visible/focused YouTube search input. */
    fun typeIntoYouTubeSearch(query: String): Boolean {
        val root = youtubeRoot() ?: return false
        if (query.isBlank() || looksSensitive(query)) return false
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf {
            it.isVisibleToUser && !it.isPassword
        } ?: findVisibleNode(root) { node ->
            (node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true) &&
                node.isVisibleToUser && !node.isPassword
        } ?: return false
        val label = field.text?.toString().orEmpty() + " " + field.contentDescription?.toString().orEmpty()
        if (com.kayai.assistant.ai.KayaTaskSafety.isSensitiveFieldLabel(label)) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
        }
        val wrote = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (wrote) runCatching { field.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        return wrote
    }

    /** Submits the typed YouTube search query via the keyboard IME action. */
    fun submitYouTubeSearch(): Boolean {
        if (!isYouTubeForeground()) return false
        return pressEnter()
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
        val bounds = Rect()
        runCatching { node.getBoundsInScreen(bounds) }
        if (!bounds.isEmpty) showActionCursor(bounds.centerX(), bounds.centerY())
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
        if (bounds.isEmpty) return false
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

    private fun isSensitivePackage(pkg: String): Boolean =
        com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitiveApp(pkg)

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
