package com.kayai.assistant

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.kayai.assistant.voice.KayaVoiceState
import com.kayai.orb.KayaOrbView

/**
 * Compose wrapper around the GL Kaya orb (com.kayai.orb.KayaOrbView, ported
 * from the Joyride-derived standalone code): glass body shapes (ORB /
 * SQUIRCLE / DROP) with a glowing Kaya logo inside (WAVE_K / VOICE / ORBIT).
 * Drag to spin; a tap fires [onTap] (tap-to-talk in the app).
 * The inside logo follows the voice state: Listening/Interrupted shows the
 * Voice bars, Thinking shows Orbit, Speaking shows Wave K, and Idle falls
 * back to the user's chosen/default logo.
 */
@Composable
internal fun KayaOrbAvatar(
    modifier: Modifier = Modifier,
    state: KayaVoiceState = KayaVoiceState.IDLE,
    shape: Int? = null,
    logo: Int? = null,
    level: Float = 0.12f,
    interactive: Boolean = true,
    onTap: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("kayai_voice_studio", Context.MODE_PRIVATE)
    }
    val effectiveShape = shape ?: remember(prefs) { prefs.getInt("orb_shape", KayaOrbView.ORB) }
    val userLogo = logo ?: remember(prefs) { prefs.getInt("orb_logo", KayaOrbView.WAVE_K) }
    val effectiveLogo = when (state) {
        KayaVoiceState.LISTENING, KayaVoiceState.INTERRUPTED -> KayaOrbView.VOICE
        KayaVoiceState.THINKING -> KayaOrbView.ORBIT
        KayaVoiceState.SPEAKING -> KayaOrbView.WAVE_K
        else -> userLogo
    }
    var orbView by remember { mutableStateOf<KayaOrbView?>(null) }
    SideEffect {
        orbView?.apply {
            setShape(effectiveShape)
            setLogo(effectiveLogo)
            setVoiceLevel(level)
            isEnabled = interactive
            if (onTap != null) setOnTap { onTap() }
        }
    }
    AndroidView(
        factory = { ctx ->
            KayaOrbView(ctx).also { view ->
                view.setShape(effectiveShape)
                view.setLogo(effectiveLogo)
                view.setVoiceLevel(level)
                view.isEnabled = interactive
                if (onTap != null) view.setOnTap { onTap() }
                orbView = view
            }
        },
        // Overscan the GL surface beyond the visible orb so there is no square
        // TextureView wall for the body to hit while being dragged.
        modifier = modifier.graphicsLayer { scaleX = 1.26f; scaleY = 1.26f }
    )
}
