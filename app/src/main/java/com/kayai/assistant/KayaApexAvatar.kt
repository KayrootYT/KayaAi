package com.kayai.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kayai.assistant.voice.KayaVoiceState
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sin

/**
 * Handle to drive the WebGL Apex avatar imperatively (for example replay the assembly intro).
 */
internal class KayaApexAvatarHandle {
    private var view: ApexAvatarWebView? = null

    internal fun attach(target: ApexAvatarWebView?) {
        view = target
    }

    fun replayAssembly() {
        view?.replayAssembly()
    }
}

/**
 * Lightweight Android shell around the local WebGL scene in assets/avatar/index.html.
 * The scene renders the particle/topographic Apex avatar fully offline (no remote assets).
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
internal class ApexAvatarWebView(context: Context) : WebView(context) {
    private var pageReady = false
    private var desiredMode = "idle"
    private var desiredLevel = 0f
    private var desiredSubtitle = ""
    private var lastSentMode = ""
    private var lastSentLevel = -1f
    private var lastSentSubtitle = ""
    private var desiredHudVisible = true
    private var desiredCaptionVisible = true
    private var lastHudVisible = true
    private var lastCaptionVisible = true
    private var interactive = true
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false
    var tapListener: (() -> Unit)? = null

    private fun touchSlopPx(): Float = 12f * resources.displayMetrics.density

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downAt = android.os.SystemClock.uptimeMillis()
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlopPx() || abs(event.y - downY) > touchSlopPx()) {
                    moved = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved && android.os.SystemClock.uptimeMillis() - downAt < 700L) {
                    performClick()
                    post { tapListener?.invoke() }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun setOverlayVisibility(showHud: Boolean, showCaption: Boolean) {
        desiredHudVisible = showHud
        desiredCaptionVisible = showCaption
        pushVisibility(force = false)
    }

    fun setInteractive(enabled: Boolean) {
        interactive = enabled
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            post {
                pageReady = true
                pushVisibility(force = true)
                pushState(force = true)
                pushSubtitle(force = true)
            }
        }

        @JavascriptInterface
        fun onTap() {
            post { tapListener?.invoke() }
        }
    }

    init {
        setBackgroundColor(android.graphics.Color.rgb(5, 10, 24))
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = true
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                // The page itself calls KayaBridge.onReady() once the shader is live.
                // This is only a fallback in case the bridge callback is delayed.
                postDelayed({
                    if (!pageReady) {
                        pageReady = true
                        pushVisibility(force = true)
                        pushState(force = true)
                        pushSubtitle(force = true)
                    }
                }, 450L)
            }
        }
        addJavascriptInterface(Bridge(), "KayaBridge")
        loadUrl("file:///android_asset/avatar/index.html")
    }

    fun applyState(state: KayaVoiceState, level: Float) {
        desiredMode = when (state) {
            KayaVoiceState.IDLE, KayaVoiceState.ERROR -> "idle"
            KayaVoiceState.LISTENING, KayaVoiceState.INTERRUPTED -> "listening"
            KayaVoiceState.THINKING -> "thinking"
            KayaVoiceState.SPEAKING -> "speaking"
        }
        desiredLevel = level.coerceIn(0f, 1f)
        pushState(force = false)
    }

    fun applySubtitle(text: String) {
        desiredSubtitle = text.take(220)
        pushSubtitle(force = false)
    }

    fun replayAssembly() {
        if (!pageReady) return
        evaluateJavascript("window.KayaAvatar&&KayaAvatar.replayAssembly()", null)
    }

    private fun pushState(force: Boolean) {
        if (!pageReady) return
        if (force || desiredMode != lastSentMode) {
            lastSentMode = desiredMode
            evaluateJavascript(
                "window.KayaAvatar&&KayaAvatar.setState(${JSONObject.quote(desiredMode)})",
                null
            )
        }
        if (force || abs(desiredLevel - lastSentLevel) >= 0.015f) {
            lastSentLevel = desiredLevel
            evaluateJavascript(
                "window.KayaAvatar&&KayaAvatar.setLevel(${String.format(java.util.Locale.US, "%.3f", desiredLevel)})",
                null
            )
        }
    }

    private fun pushSubtitle(force: Boolean) {
        if (!pageReady) return
        if (force || desiredSubtitle != lastSentSubtitle) {
            lastSentSubtitle = desiredSubtitle
            evaluateJavascript(
                "window.KayaAvatar&&KayaAvatar.setSubtitle(${JSONObject.quote(desiredSubtitle)})",
                null
            )
        }
    }

    private fun pushVisibility(force: Boolean) {
        if (!pageReady) return
        if (force || desiredHudVisible != lastHudVisible) {
            lastHudVisible = desiredHudVisible
            evaluateJavascript(
                "window.KayaAvatar&&KayaAvatar.setHudVisible(${if (desiredHudVisible) "true" else "false"})",
                null
            )
        }
        if (force || desiredCaptionVisible != lastCaptionVisible) {
            lastCaptionVisible = desiredCaptionVisible
            evaluateJavascript(
                "window.KayaAvatar&&KayaAvatar.setCaptionVisible(${if (desiredCaptionVisible) "true" else "false"})",
                null
            )
        }
    }
}

/**
 * WebGL Apex avatar: blue topographic energy bust, amber speech-reactive face, particle cloud
 * and status HUD. Drop-in for hero / voice screens when the Apex character is selected.
 */
@Composable
internal fun KayaApexAvatar(
    state: KayaVoiceState,
    level: Float,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    handle: KayaApexAvatarHandle? = null,
    interactive: Boolean = true,
    showHud: Boolean = true,
    showCaption: Boolean = true,
    onTap: (() -> Unit)? = null,
) {
    val resolvedHandle = handle ?: remember { KayaApexAvatarHandle() }
    AndroidView(
        factory = { context ->
            ApexAvatarWebView(context).also { resolvedHandle.attach(it) }
        },
        update = { view ->
            view.setInteractive(interactive)
            view.setOverlayVisibility(showHud, showCaption)
            view.tapListener = onTap
            view.applyState(state, level)
            view.applySubtitle(subtitle.orEmpty())
        },
        onRelease = { view ->
            resolvedHandle.attach(null)
            view.destroy()
        },
        modifier = modifier
    )
}

/**
 * Full-screen Apex avatar preview with demo state controls. Uses the same local WebGL scene
 * that drives Home / Live Voice when Apex is the selected character.
 */
@Composable
internal fun KayaApexAvatarScreen(onBack: () -> Unit, onOpenLiveVoice: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    val handle = remember { KayaApexAvatarHandle() }
    var demoState by remember { mutableStateOf(KayaVoiceState.IDLE) }
    var demoLevel by remember { mutableFloatStateOf(0f) }
    val demoLine = "Main yahan hoon, Kaya. Aapki awaaz sun rahi hoon."

    LaunchedEffect(demoState) {
        while (true) {
            val now = withFrameNanos { it }
            val sec = now / 1_000_000_000.0
            demoLevel = when (demoState) {
                KayaVoiceState.SPEAKING ->
                    (0.30 + 0.42 * abs(sin(sec * 7.3)) + 0.20 * abs(sin(sec * 13.1))).toFloat().coerceIn(0f, 1f)
                KayaVoiceState.LISTENING ->
                    (0.08 + 0.10 * abs(sin(sec * 2.9))).toFloat().coerceIn(0f, 1f)
                else -> 0f
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF050A18))) {
        KayaApexAvatar(
            state = demoState,
            level = demoLevel,
            handle = handle,
            onTap = onOpenLiveVoice,
            modifier = Modifier.fillMaxSize()
        )

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text("‹ Back", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        GlassCard(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .navigationBarsPadding().padding(horizontal = 14.dp, vertical = 12.dp),
            corner = 24.dp,
            strong = true
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Apex Energy Avatar",
                    color = colors.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Text(
                    "Tap avatar to start live voice, ya neeche state chuno. Yehi live WebGL avatar Home / Voice screen par Apex character ke saath chalta hai.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        label = "Idle",
                        accent = Color(0xFF7FB6FF),
                        active = demoState == KayaVoiceState.IDLE,
                        onClick = { demoState = KayaVoiceState.IDLE }
                    )
                    GlassPill(
                        label = "Listening",
                        accent = Color(0xFF35DCFF),
                        active = demoState == KayaVoiceState.LISTENING,
                        onClick = { demoState = KayaVoiceState.LISTENING }
                    )
                    GlassPill(
                        label = "Speaking",
                        accent = Color(0xFFFFB347),
                        active = demoState == KayaVoiceState.SPEAKING,
                        onClick = { demoState = KayaVoiceState.SPEAKING }
                    )
                }
                if (demoState == KayaVoiceState.SPEAKING) {
                    Text(
                        "“$demoLine”",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
                KayaGradientButton(
                    text = "Start Live Voice",
                    onClick = onOpenLiveVoice,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            demoState = KayaVoiceState.IDLE
                            handle.replayAssembly()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Replay Assembly", maxLines = 1) }
                    KayaGradientButton(
                        text = if (demoState == KayaVoiceState.SPEAKING) "Stop Speaking" else "Test Speaking",
                        onClick = {
                            demoState = if (demoState == KayaVoiceState.SPEAKING) KayaVoiceState.LISTENING
                            else KayaVoiceState.SPEAKING
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
