package com.kayai.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.kayai.assistant.device.KayaScreenCursor
import com.kayai.assistant.device.KayaScreenTargetPolicy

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
    private var screenCursor: KayaScreenCursor? = null
    @Volatile private var screenElements: List<ScreenElement> = emptyList()
    @Volatile private var screenGeneration: Int = 0
    @Volatile private var screenStale: Boolean = true
    private var lastContentInvalidateMs: Long = 0L
    @Volatile var currentPackageName: String = ""
        private set
    @Volatile var currentClassName: String = ""
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        screenCursor = KayaScreenCursor(this)
    }

    /** True for Kaya's own windows, system UI and blank packages. */
    private fun isOwnOrSystemPackage(pkg: String): Boolean =
        pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui"

    /** Invalidates every `#N` handle from the last [readScreenElements] snapshot. */
    private fun invalidateScreenElements() {
        screenStale = true
        screenElements = emptyList()
    }

    private fun rememberForegroundPackage(pkg: String) {
        if (pkg.isNotBlank() && !isOwnOrSystemPackage(pkg)) currentPackageName = pkg
    }

    /**
     * Returns the root of the app the user is actually looking at. rootInActiveWindow can be
     * null or point at Kaya/system windows during transitions or while a non-focusable overlay
     * is showing, so fall back to the active application window in the interactive window list
     * (the same approach Maya's accessibility service uses).
     */
    private fun activeRoot(): AccessibilityNodeInfo? {
        val direct = runCatching { rootInActiveWindow }.getOrNull()
        val directPkg = direct?.packageName?.toString().orEmpty()
        if (direct != null && !isOwnOrSystemPackage(directPkg)) {
            rememberForegroundPackage(directPkg)
            return direct
        }
        val allWindows = runCatching { windows }.getOrNull().orEmpty()
        var bestRoot: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE
        for (window in allWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { window.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (isOwnOrSystemPackage(pkg)) continue
            val score = (if (window.isActive) 4 else 0) + (if (window.isFocused) 2 else 0) + window.layer
            if (score > bestScore) {
                bestScore = score
                bestRoot = root
            }
        }
        if (bestRoot != null) {
            rememberForegroundPackage(bestRoot.packageName?.toString().orEmpty())
            return bestRoot
        }
        return direct?.takeIf { !isOwnOrSystemPackage(directPkg) }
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
            val ignored = imeWindow || isOwnOrSystemPackage(pkg) ||
                pkg.contains("inputmethod", ignoreCase = true) ||
                pkg.endsWith(".ime", ignoreCase = true)
            if (!ignored) {
                currentPackageName = pkg
                event.className?.toString()?.takeIf { it.isNotBlank() }?.let { currentClassName = it }
                // Any real window change invalidates old element ids; the agent must re-read.
                if (!screenStale || screenElements.isNotEmpty()) invalidateScreenElements()
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            // Compose/fragment transitions inside the same activity do not fire a window
            // state change. Debounced content invalidation keeps #N handles fresh.
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastContentInvalidateMs > 450L) {
                val pkg = event.packageName?.toString().orEmpty()
                if (!isOwnOrSystemPackage(pkg) && !pkg.contains("inputmethod", ignoreCase = true)) {
                    lastContentInvalidateMs = now
                    screenGeneration++
                    invalidateScreenElements()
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
        val root = activeRoot() ?: run {
            invalidateScreenElements()
            return "Current screen read nahi ho paya."
        }
        val pkg = root.packageName?.toString().orEmpty().ifBlank { currentPackageName }
        if (pkg.isBlank() || isSensitivePackage(pkg)) {
            invalidateScreenElements()
            return "Screen hidden for privacy."
        }
        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)

        val collected = mutableListOf<ScreenElement>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || collected.size >= 52) return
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
            // Label-less icon buttons are listed too (as "(icon)"), so the agent can TAP_ID them;
            // containers that merely wrap labelled children are skipped to avoid duplicates.
            val unlabeledIcon = node.isClickable && label.isBlank() && !hasLabelledDescendant(node)
            val interesting = hasArea && (label.length in 1..120 || node.isEditable || unlabeledIcon)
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
                if (collected.size >= 52) break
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
            val label = when {
                el.text.isNotBlank() -> "\"${el.text.take(70)}\""
                el.description.isNotBlank() -> "(icon) \"${el.description.take(70)}\""
                else -> "(icon) ${el.className.substringAfterLast('.').ifBlank { "button" }.take(40)}"
            }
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
        if (!screenAwarenessAllowed()) return "Screen awareness OFF hai."
        screenAgentBlockReason()?.let { return it }
        val element = screenElements.firstOrNull { it.id == id }
            ?: return "Element #$id nahi mila. Pehle READ_SCREEN karo."
        if (screenStale) return "Screen badal gayi; #$id purana ho gaya. Naya READ_SCREEN karo."
        val root = activeRoot() ?: return "Current screen read nahi hua."
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != element.packageName) {
            invalidateScreenElements()
            return "Screen badal gayi; #$id purana ho gaya. Naya READ_SCREEN karo."
        }
        if (isSensitivePackage(pkg)) return "Sensitive app par tap blocked hai."
        val metrics = resources.displayMetrics
        if (!KayaScreenTargetPolicy.isSafeTarget(
                left = element.left,
                top = element.top,
                right = element.right,
                bottom = element.bottom,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
            )
        ) {
            invalidateScreenElements()
            return "Target bounds unclear/off-screen hain; safety ke liye tap roka. Screen dobara read karo."
        }
        val node = runCatching { findElementNode(root, element) }.getOrNull()
        val nowRoot = activeRoot()
        if (nowRoot == null || nowRoot.packageName?.toString().orEmpty() != pkg) {
            invalidateScreenElements()
            return "Screen badal gayi; action ruk gaya. Naya READ_SCREEN karo."
        }
        if (node != null && clickNodeOrParent(node)) {
            return "Tapped #$id: ${element.labelPreview()}"
        }
        val label = element.labelPreview()
        if (label.isNotBlank() && clickByText(label)) {
            return "Tapped #$id via label match: $label"
        }
        val cx = (element.left + element.right) / 2
        val cy = (element.top + element.bottom) / 2
        return if (tapAt(cx, cy)) "Tapped #$id at $cx,$cy: $label"
        else "Tap #$id fail hua."
    }

    /** Label shown for a `#id` in the latest snapshot; used for final-step confirmation checks. */
    fun elementLabel(id: Int): String? =
        screenElements.firstOrNull { it.id == id }?.let { el ->
            listOf(el.text, el.description).filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() }
        }

    /** Resolves a snapshot element to the best live node by bounds overlap + label compatibility. */
    private fun findElementNode(root: AccessibilityNodeInfo, element: ScreenElement): AccessibilityNodeInfo? {
        val wanted = Rect(element.left, element.top, element.right, element.bottom)
        val checks = listOf(element.text, element.description).filter { it.isNotBlank() }.map { it.take(40).trim() }
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0f
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 16 || !node.isVisibleToUser || node.isPassword) return
            val r = Rect()
            runCatching { node.getBoundsInScreen(r) }
            if (!r.isEmpty) {
                val interLeft = maxOf(r.left, wanted.left)
                val interTop = maxOf(r.top, wanted.top)
                val interRight = minOf(r.right, wanted.right)
                val interBottom = minOf(r.bottom, wanted.bottom)
                val iw = interRight - interLeft
                val ih = interBottom - interTop
                if (iw > 0 && ih > 0) {
                    val inter = iw.toLong() * ih.toLong()
                    val union = r.width().toLong() * r.height() + wanted.width().toLong() * wanted.height() - inter
                    val iou = inter.toFloat() / union.coerceAtLeast(1L)
                    val label = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).trim()
                    val compatible = checks.isEmpty() || checks.any { label.contains(it, ignoreCase = true) }
                    if (iou >= 0.45f && compatible) {
                        val score = iou +
                            (if (node.isClickable || node.isEditable) 0.15f else 0f) +
                            (if (r == wanted) 0.25f else 0f)
                        if (score > bestScore) {
                            bestScore = score
                            best = node
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return best
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        cursorHandler.removeCallbacksAndMessages(null)
        screenCursor?.destroy()
        screenCursor = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Captures a lightweight, privacy-safe summary of what is currently visible on screen.
     * Skips password inputs and caps output to avoid latency or bloated prompts.
     */
    fun captureScreenContext(maxChars: Int = 1_100): String {
        if (!screenAwarenessAllowed()) return ""
        val root = activeRoot() ?: return ""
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

    /**
     * Taps the best visible control matching [text] across text, contentDescription, hintText,
     * and stateDescription in a single ranked pass:
     * exact > prefix > contains > normalized > token-overlap fuzzy match.
     */
    fun clickByText(text: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = activeRoot() ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val wanted = text.trim()
        if (wanted.isBlank()) return false
        val probe = normalizeLabel(wanted)
        val probeTokens = labelTokens(wanted)
        if (probe.isBlank()) return false
        val screenRect = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)

        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE

        fun scoreLabel(candidate: AccessibilityNodeInfo, raw: String, isDescription: Boolean) {
            val value = raw.trim()
            if (value.isBlank()) return
            val lower = value.lowercase()
            val norm = normalizeLabel(value)
            val rank = when {
                lower == wanted.lowercase() || norm == probe -> 0
                lower.startsWith(wanted.lowercase()) || norm.startsWith(probe) -> 1
                lower.contains(wanted.lowercase()) || norm.contains(probe) -> 2
                probeTokens.size >= 2 -> {
                    val vTokens = labelTokens(value)
                    val overlap = probeTokens.count { it in vTokens }
                    if (overlap >= 2 || (overlap * 2 >= probeTokens.size && vTokens.isNotEmpty())) 3 else return
                }
                probeTokens.size == 1 && probe.length >= 3 && labelTokens(value).any { it.startsWith(probe) || probe.startsWith(it) && it.length >= 3 } -> 3
                else -> return
            }
            val bounds = Rect()
            runCatching { candidate.getBoundsInScreen(bounds) }
            if (bounds.isEmpty || !Rect.intersects(bounds, screenRect)) return
            val clickableSelf = candidate.isClickable || candidate.isEditable || hasClickAction(candidate)
            val clickablePenalty = if (clickableSelf) 0 else 4
            val descPenalty = if (isDescription) 1 else 0
            val lengthPenalty = ((value.length - wanted.length).coerceAtLeast(0)).coerceAtMost(80) / 20
            val score = rank * 12 + clickablePenalty + descPenalty + lengthPenalty
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }

        val seen = HashSet<AccessibilityNodeInfo>()
        fun consider(candidate: AccessibilityNodeInfo) {
            if (!candidate.isVisibleToUser || candidate.isPassword) return
            if (!seen.add(candidate)) return
            scoreLabel(candidate, candidate.text?.toString().orEmpty(), false)
            scoreLabel(candidate, candidate.contentDescription?.toString().orEmpty(), true)
            scoreLabel(candidate, candidate.hintText?.toString().orEmpty(), true)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                scoreLabel(candidate, candidate.stateDescription?.toString().orEmpty(), true)
            }
        }

        runCatching { root.findAccessibilityNodeInfosByText(wanted).orEmpty() }
            .getOrDefault(emptyList())
            .forEach { node -> if (node != null) consider(node) }
        // Always scan the visible tree too so an exact clickable icon/description beats a weak text match.
        walkVisibleNodes(root) { node -> consider(node) }
        val node = best ?: return false
        // Abort if the foreground window changed while scanning the tree.
        val current = activeRoot()
        if (current == null || current.packageName?.toString().orEmpty() != root.packageName?.toString().orEmpty()) {
            invalidateScreenElements()
            return false
        }
        return clickNodeOrParent(node)
    }

    private fun normalizeLabel(raw: String): String =
        raw.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun labelTokens(raw: String): Set<String> =
        Regex("[\\p{L}\\p{N}]{2,}").findAll(raw.lowercase()).map { it.value }.toSet()

    private fun hasClickAction(node: AccessibilityNodeInfo): Boolean =
        runCatching {
            node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
        }.getOrDefault(false)

    /** Clicks a visible content-description/icon label when text lookup is insufficient. */
    fun clickByDescription(description: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = activeRoot() ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val wanted = description.trim()
        if (wanted.isBlank()) return false
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        walkVisibleNodes(root) { candidate ->
            if (candidate.isPassword) return@walkVisibleNodes
            val value = candidate.contentDescription?.toString().orEmpty().trim()
            if (value.isBlank()) return@walkVisibleNodes
            val lower = value.lowercase()
            val probe = wanted.lowercase()
            val rank = when {
                lower == probe -> 0
                lower.startsWith(probe) -> 1
                lower.contains(probe) -> 2
                else -> return@walkVisibleNodes
            }
            val clickablePenalty = if (candidate.isClickable || candidate.isEditable) 0 else 1
            val lengthPenalty = ((value.length - wanted.length).coerceAtLeast(0)).coerceAtMost(60) / 30
            val score = rank * 10 + clickablePenalty + lengthPenalty
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        val node = best ?: return false
        return clickNodeOrParent(node)
    }

    /** Coordinate fallback used only when Screen Agent is explicitly enabled. */
    fun tapAt(x: Int, y: Int): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        if (x !in 0 until w || y !in 0 until h) return false
        val root = activeRoot() ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        showActionCursor(x, y)
        return dispatchTapGesture(x, y)
    }

    /**
     * Returns a compact semantic UI tree for planning. Passwords and sensitive
     * apps are excluded; each node is bounded and output is strictly capped.
     */
    fun captureUiSnapshot(maxChars: Int = 3_500): String {
        if (!screenAwarenessAllowed()) return ""
        val root = activeRoot() ?: return ""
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
        val root = activeRoot() ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(500L, 1_800L))
        screenCursor?.moveToAndTap(x, y, longPress = true)
        val dispatched = runCatching { dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null) }
            .getOrDefault(false)
        if (dispatched) invalidateScreenElements()
        return dispatched
    }

    /** Performs a bounded swipe gesture after checking app policy and screen bounds. */
    fun swipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Long = 320L): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        if (listOf(startX, endX).any { it !in 0 until w } || listOf(startY, endY).any { it !in 0 until h }) return false
        val root = activeRoot() ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val clampedDuration = durationMs.coerceIn(120L, 1_500L)
        val path = Path().apply {
            moveTo(startX.toFloat(), startY.toFloat())
            lineTo(endX.toFloat(), endY.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, clampedDuration)
        screenCursor?.animateSwipe(startX, startY, endX, endY, clampedDuration)
        val dispatched = runCatching { dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null) }
            .getOrDefault(false)
        if (dispatched) invalidateScreenElements()
        return dispatched
    }

    /** Visits every visible node in the active tree (bounded for latency). Callers filter passwords. */
    private fun walkVisibleNodes(
        root: AccessibilityNodeInfo,
        maxNodes: Int = 1_500,
        visit: (AccessibilityNodeInfo) -> Unit
    ) {
        var seen = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 20 || seen >= maxNodes) return
            if (!node.isVisibleToUser) return
            seen++
            visit(node)
            for (i in 0 until node.childCount) {
                if (seen >= maxNodes) break
                walk(runCatching { node.getChild(i) }.getOrNull(), depth + 1)
            }
        }
        walk(root, 0)
    }

    /** True when a clickable container wraps labelled children (so the container itself is not listed twice). */
    private fun hasLabelledDescendant(node: AccessibilityNodeInfo, depth: Int = 0): Boolean {
        if (depth >= 3) return false
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            if (!child.isVisibleToUser) continue
            if (!child.text.isNullOrBlank() || !child.contentDescription.isNullOrBlank() || child.isEditable) return true
            if (hasLabelledDescendant(child, depth + 1)) return true
        }
        return false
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
        val root = activeRoot() ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (!isYouTubePkg(pkg) || isSensitivePackage(pkg)) return null
        return root
    }

    /** True when YouTube (or YouTube Music) currently owns the active screen. */
    fun isYouTubeForeground(): Boolean {
        val pkg = activeRoot()?.packageName?.toString().orEmpty().ifBlank { currentPackageName }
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
        val bounds: Rect,
        val top: Int,
        val height: Int,
    )

    private fun youtubeResultCandidates(): List<YouTubeCandidate> {
        val root = youtubeRoot() ?: return emptyList()
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val found = mutableListOf<YouTubeCandidate>()
        val excluded = setOf(
            "search", "voice search", "search youtube", "search videos", "filters", "filter", "home", "shorts",
            "subscriptions", "you", "create", "menu", "more options", "action menu", "back", "navigate up",
            "notifications", "cast", "account", "sign in", "allow", "cancel", "skip ad",
            "play", "pause", "next", "previous", "shuffle", "repeat", "subscribe", "share", "save",
            "download", "go to channel", "play next", "add to queue", "watch later"
        )
        fun boundsOf(node: AccessibilityNodeInfo): Rect = Rect().also { node.getBoundsInScreen(it) }

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 18 || found.size >= 50) return
            if (!node.isVisibleToUser || node.isPassword) return
            val text = node.text?.toString().orEmpty().trim()
            val descText = node.contentDescription?.toString().orEmpty().trim()
            val combined = (descText + " " + text).replace(Regex("\\s+"), " ").trim()
            if (combined.length in 6..320) {
                val lower = combined.lowercase()
                val nodeBounds = boundsOf(node)
                var clickable: AccessibilityNodeInfo? = node
                var hops = 0
                while (clickable != null && !clickable.isClickable && !hasClickAction(clickable) && hops < 10) {
                    clickable = runCatching { clickable?.parent }.getOrNull()
                    hops++
                }
                val cardBounds = if (clickable != null) boundsOf(clickable) else nodeBounds
                val isNavOrChrome = excluded.any { lower == it || lower.startsWith("$it ") } &&
                    !lower.contains("views") && !lower.contains("ago") && !Regex("\\d+:\\d+").containsMatchIn(lower) &&
                    !lower.contains("लाख") && !lower.contains("करोड़") && !lower.contains("व्यु")
                val looksAd = lower.contains("sponsored") || lower.startsWith("ad ") || lower == "ad"
                val looksLikeVideoMeta = Regex("\\b(views?|subscribers?|ago|minutes?|seconds?|mins?|hours?|days?|weeks?|months?|years?|lakh|crore|cr)\\b").containsMatchIn(lower) ||
                    Regex("\\d+:\\d{2}").containsMatchIn(lower) ||
                    Regex("\\b\\d+(?:\\.\\d+)?\\s*[kmb]\\b").containsMatchIn(lower) ||
                    listOf("लाख", "करोड़", "व्युज़", "व्युज", "पहले", "दिन", "साल", "घंटे", "महीने", "मिनट").any { lower.contains(it) }
                val reasonableBounds = cardBounds.width() > screenW * 0.50f &&
                    cardBounds.height() in (screenH * 40 / 1000)..(screenH * 58 / 100) &&
                    cardBounds.top > (screenH * 0.10f).toInt() &&
                    cardBounds.bottom < (screenH * 0.94f).toInt()
                val hasClickableCard = clickable != null && reasonableBounds
                val hasMetaBounds = nodeBounds.width() > screenW * 0.30f &&
                    nodeBounds.top > (screenH * 0.10f).toInt() &&
                    nodeBounds.bottom < (screenH * 0.92f).toInt()
                val hasTitleShape = combined.length >= 8 && !isNavOrChrome && !looksAd
                if (hasTitleShape && (hasClickableCard || (looksLikeVideoMeta && hasMetaBounds))) {
                    val targetBounds = if (reasonableBounds) cardBounds else nodeBounds
                    found += YouTubeCandidate(node, targetBounds, targetBounds.top, targetBounds.height())
                }
            }
            for (i in 0 until node.childCount) {
                if (found.size >= 50) break
                walk(runCatching { node.getChild(i) }.getOrNull(), depth + 1)
            }
        }
        runCatching { walk(root, 0) }
        // Keep the topmost distinct cards; one result row may expose several text nodes.
        return found
            .sortedWith(compareBy<YouTubeCandidate> { it.top }.thenByDescending { it.height })
            .fold(mutableListOf<YouTubeCandidate>()) { acc, item ->
                if (acc.none { kotlin.math.abs(it.top - item.top) < 36 }) acc += item
                acc
            }
    }

    /** True when at least one top-of-results video card is visible right now. */
    fun hasYouTubeResults(): Boolean = youtubeResultCandidates().isNotEmpty()

    /**
     * Picks a result from the observed YouTube search list and taps it.
     * When [forceGesture] is true, bypasses ACTION_CLICK (which modern Litho cards can ignore)
     * and glides the cursor directly onto the safe thumbnail/center area with a real touch gesture.
     */
    fun clickYouTubeResult(index: Int = 0, forceGesture: Boolean = false): Boolean {
        if (!isYouTubeForeground()) return false
        val candidates = youtubeResultCandidates()
        val candidate = candidates.getOrNull(index) ?: return false
        if (forceGesture) {
            val w = resources.displayMetrics.widthPixels
            val h = resources.displayMetrics.heightPixels
            val b = candidate.bounds
            // Aim at the safe upper-middle area of the card to avoid 3-dot menus & channel avatars.
            val tx = (b.left + b.width() * 0.45f).toInt().coerceIn(0, (w - 1).coerceAtLeast(0))
            val ty = (b.top + b.height() * 0.42f).toInt().coerceIn(0, (h - 1).coerceAtLeast(0))
            showActionCursor(tx, ty)
            return dispatchTapGesture(tx, ty)
        }
        return clickNodeOrParent(candidate.node)
    }

    /** Opens YouTube's search field from the home/browse screen. */
    fun openYouTubeSearch(): Boolean {
        val root = youtubeRoot() ?: return false
        val node = findVisibleNode(root) { candidate ->
            val label = (candidate.contentDescription?.toString().orEmpty() + " " +
                candidate.text?.toString().orEmpty()).trim().lowercase()
            if (label.contains("voice search") || label.contains("voice-search") || label.contains("mic")) return@findVisibleNode false
            val matches = label == "search" || label == "search youtube" || label == "search videos" ||
                label == "search youtube videos" || label.startsWith("search ") || label.contains("search youtube")
            matches && (candidate.isClickable || hasClickAction(candidate))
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
        val b = Rect()
        runCatching { field.getBoundsInScreen(b) }
        if (!b.isEmpty) screenCursor?.moveToAndType(b.centerX(), b.centerY())
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
        }
        val wrote = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
        if (wrote) runCatching { field.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        return wrote
    }

    /** Submits the typed YouTube search query via IME action or first autocomplete row fallback. */
    fun submitYouTubeSearch(): Boolean {
        if (!isYouTubeForeground()) return false
        if (pressEnter()) return true
        // Fallback: tap the top YouTube search suggestion row directly under the search bar.
        val root = youtubeRoot() ?: return false
        val screenH = resources.displayMetrics.heightPixels
        val screenW = resources.displayMetrics.widthPixels
        val suggestion = findVisibleNode(root) { node ->
            val r = Rect()
            runCatching { node.getBoundsInScreen(r) }
            val text = node.text?.toString().orEmpty().trim()
            text.length in 2..80 &&
                !text.equals("search", true) &&
                r.top in (screenH * 0.08f).toInt()..(screenH * 0.24f).toInt() &&
                r.width() > screenW * 0.30f &&
                (node.isClickable || hasClickAction(node))
        }
        if (suggestion != null) return clickNodeOrParent(suggestion)
        return false
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        runCatching { node.getBoundsInScreen(bounds) }
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val visible = Rect(bounds).apply { intersect(0, 0, screenW - 1, screenH - 1) }
        val tapX = if (!visible.isEmpty) visible.centerX() else bounds.centerX().coerceIn(0, (screenW - 1).coerceAtLeast(0))
        val tapY = if (!visible.isEmpty) visible.centerY() else bounds.centerY().coerceIn(0, (screenH - 1).coerceAtLeast(0))
        if (!bounds.isEmpty) showActionCursor(tapX, tapY)
        // Editable fields need the click/focus directly; clicking a wrapping row may not open the keyboard.
        if (node.isEditable) {
            val clickedField = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (clickedField) {
                runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
                invalidateScreenElements()
                return true
            }
            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        }
        var target: AccessibilityNodeInfo? = node
        var hops = 0
        while (target != null && !target.isClickable && !hasClickAction(target) && hops < 8) {
            target = runCatching { target?.parent }.getOrNull()
            hops++
        }
        if (target != null && target.isEnabled &&
            runCatching { target.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
        ) {
            invalidateScreenElements()
            return true
        }
        // Fallback: tap clamped center of visible bounds with a quick gesture and wait for completion off-main-thread.
        if (bounds.isEmpty || screenW <= 0 || screenH <= 0) return false
        return dispatchTapGesture(tapX, tapY)
    }

    /** Dispatches a single tap gesture and awaits completion when called off the main thread. */
    private fun dispatchTapGesture(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val isMain = Looper.myLooper() == Looper.getMainLooper()
        if (isMain) {
            val dispatched = runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
            if (dispatched) invalidateScreenElements()
            return dispatched
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val dispatched = runCatching {
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed.set(true)
                    finished.set(true)
                    latch.countDown()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    completed.set(false)
                    finished.set(true)
                    latch.countDown()
                }
            }, cursorHandler)
        }.getOrDefault(false)
        if (!dispatched) return false
        runCatching { latch.await(1_200L, java.util.concurrent.TimeUnit.MILLISECONDS) }
        invalidateScreenElements()
        return if (finished.get()) completed.get() else dispatched
    }

    /**
     * One-shot privacy-safe screenshot via Android 11+ AccessibilityService.takeScreenshot.
     * Used as fallback when MediaProjection isn't active. Never captures sensitive apps.
     * Must be called off the main thread.
     */
    fun captureScreenshotJpeg(maxWidth: Int = 1080, quality: Int = 75): ByteArray? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return null
        if (!screenAwarenessAllowed()) return null
        val pkg = activeRoot()?.packageName?.toString().orEmpty().ifBlank { currentPackageName }
        if (pkg.isNotBlank() && isSensitivePackage(pkg)) return null
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<ByteArray?>(null)
        runCatching {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hw = screenshot.hardwareBuffer
                            val cs = screenshot.colorSpace
                            val wrapped = android.graphics.Bitmap.wrapHardwareBuffer(hw, cs)
                            val software = wrapped?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            wrapped?.recycle()
                            hw.close()
                            if (software != null) {
                                try {
                                    val scaled = if (software.width > maxWidth && software.width > 0) {
                                        val h = (software.height.toLong() * maxWidth / software.width).toInt().coerceAtLeast(1)
                                        android.graphics.Bitmap.createScaledBitmap(software, maxWidth, h, true)
                                    } else software
                                    try {
                                        val out = java.io.ByteArrayOutputStream()
                                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality.coerceIn(45, 90), out)
                                        result.set(out.toByteArray())
                                    } finally {
                                        if (scaled !== software) scaled.recycle()
                                    }
                                } finally {
                                    software.recycle()
                                }
                            }
                        } catch (_: Throwable) {
                            result.set(null)
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        result.set(null)
                        latch.countDown()
                    }
                }
            )
        }.onFailure { latch.countDown() }
        runCatching { latch.await(3_000L, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return result.get()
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
        screenCursor?.animateSwipe((w * 0.5f).toInt(), startY.toInt(), (w * 0.5f).toInt(), endY.toInt(), 360L)
        val dispatched = runCatching {
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }.getOrDefault(false)
        // Scrolling moves every element; old #ids must never be reused after this.
        if (dispatched) invalidateScreenElements()
        return dispatched
    }

    /** Global navigation with the same screen-agent gate and id invalidation as other actions. */
    fun runGlobalAction(action: Int): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val done = runCatching { performGlobalAction(action) }.getOrDefault(false)
        if (done) invalidateScreenElements()
        return done
    }

    fun pressEnter(): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = activeRoot() ?: return false
        if (isSensitivePackage(root.packageName?.toString().orEmpty())) return false
        val field = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull() ?: return false
        if (field.isPassword || !field.isVisibleToUser) return false

        // ACTION_IME_ENTER is an AccessibilityAction (API 30+), not an integer
        // constant on AccessibilityNodeInfo. Never substitute a field click for
        // Enter: that can reopen the keyboard without submitting the user's form.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        val imeEnter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER
        if (field.actionList.none { it.id == imeEnter.id }) return false
        val done = runCatching { field.performAction(imeEnter.id, Bundle()) }.getOrDefault(false)
        if (done) invalidateScreenElements()
        return done
    }

    fun typeText(text: String): Boolean {
        if (!screenAwarenessAllowed() || !automationAllowed()) return false
        val root = activeRoot() ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (isSensitivePackage(pkg)) return false
        // Prefer the focused input; fall back to the first visible editable field (some apps
        // focus the field asynchronously after a tap, so FOCUS_INPUT can still be null).
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isVisibleToUser && it.isEditable && !it.isPassword }
        val field = focused ?: findVisibleNode(root) { it.isEditable && !it.isPassword && it.isVisibleToUser }
            ?: return false
        val label = (field.text?.toString().orEmpty() + " " +
            field.contentDescription?.toString().orEmpty() + " " +
            field.hintText?.toString().orEmpty())
        val sharedSensitive = com.kayai.assistant.ai.KayaTaskSafety.isSensitiveFieldLabel(label)
        if (field.isPassword || sharedSensitive || looksSensitive(text)) return false
        val b = Rect()
        runCatching { field.getBoundsInScreen(b) }
        if (!b.isEmpty) screenCursor?.moveToAndType(b.centerX(), b.centerY())
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val wrote = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
        if (wrote) invalidateScreenElements()
        return wrote
    }

    private fun showActionCursor(x: Int, y: Int) {
        screenCursor?.moveToAndTap(x, y)
    }

    /** Wakes the floating AI pointer so the user immediately sees Kaya active on screen. */
    fun wakePointer() {
        screenCursor?.wakeUp()
    }

    fun isScreenAgentReady(): Boolean = screenAgentBlockReason() == null

    /**
     * Human/model-readable reason the Screen Agent cannot act on the current screen,
     * or null when it is ready. Tells the user exactly which setting is blocking
     * instead of a misleading generic "Screen Agent OFF".
     */
    fun screenAgentBlockReason(): String? {
        val prefs = getSharedPreferences(SCREEN_AWARE_PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SCREEN_AGENT, false)) {
            return "Screen Agent OFF hai. Settings > Voice & Assistant mein Screen Agent actions ON karo."
        }
        if (!screenAwarenessAllowed()) return "Screen awareness OFF hai."
        val packageName = activeRoot()?.packageName?.toString().orEmpty()
        if (packageName.isBlank()) return "Active app detect nahi hua. App foreground mein khol ke dobara try karo."
        if (isSensitivePackage(packageName)) return "Ye banking/UPI/sensitive app Screen Agent ke liye blocked hai."
        if (!com.kayai.assistant.device.KayaScreenAgentPolicy.isAllowed(this, packageName)) {
            return "Ye app Screen Agent ki blocked list mein hai. Settings > Voice & Assistant se block hatao."
        }
        return null
    }

    /** Screen awareness is also implied by the Screen Agent switch; turning either ON is enough. */
    private fun screenAwarenessAllowed(): Boolean {
        val prefs = getSharedPreferences(SCREEN_AWARE_PREFS, MODE_PRIVATE)
        return prefs.getBoolean(KEY_SCREEN_AWARE, false) || prefs.getBoolean(KEY_SCREEN_AGENT, false)
    }

    /**
     * Screen automation is opt-in once via the global switch (Maya parity). Every normal
     * app is then controllable; sensitive banking apps and the optional user blocklist
     * always fail closed.
     */
    private fun automationAllowed(): Boolean {
        if (!getSharedPreferences(SCREEN_AWARE_PREFS, MODE_PRIVATE)
                .getBoolean(KEY_SCREEN_AGENT, false)
        ) return false
        val packageName = activeRoot()?.packageName?.toString().orEmpty()
        if (packageName.isBlank()) return false
        return com.kayai.assistant.device.KayaScreenAgentPolicy.isAllowed(this, packageName)
    }

    private fun isSensitivePackage(pkg: String): Boolean =
        com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitiveApp(pkg)

    private fun looksSensitive(value: String): Boolean =
        // Block long card/phone-like numbers and secret words, but allow short
        // house/building numbers and prices needed for address/menu selection.
        Regex("""\b(?:\d[ -]?){10,}\b""").containsMatchIn(value) ||
            listOf("otp", "password", "cvv", "passcode", "पासवर्ड", "ओटीपी").any {
                value.contains(it, ignoreCase = true)
            }

    private fun redactSensitive(value: String): String =
        value.replace(Regex("""\b(?:\d[ -]?){10,}\b"""), "[number hidden]")
            .replace(Regex("""\b(?:otp|one[- ]time password|cvv|password)\b""", RegexOption.IGNORE_CASE), "[secret hidden]")

    companion object {
        @Volatile var instance: KayAiAccessibilityService? = null
        const val SCREEN_AWARE_PREFS = "kayai_overlay_prefs"
        const val KEY_SCREEN_AWARE = "screen_awareness_enabled"
        const val KEY_SCREEN_AGENT = "screen_agent_enabled"

        /** True when Android Settings has KayaAi's Accessibility service enabled. */
        fun isAccessibilityEnabled(context: Context): Boolean {
            val cls = KayAiAccessibilityService::class.java.name
            val enabled = runCatching {
                android.provider.Settings.Secure.getString(
                    context.contentResolver,
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
            }.getOrDefault("")
            return enabled.split(':').any { it.substringAfter('/').equals(cls, ignoreCase = true) }
        }
    }
}
