package com.kayai.assistant

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import com.kayai.assistant.voice.KayaVoiceState

/**
 * Kaya 3D triangular avatar using the Joyride GL stack (KayaSkyView +
 * KayaTriRenderer + KayaTriMotion + KayaTriMesh + KayaTriShaders):
 * drag it to spin, release to settle back to the front face.
 * Falls back to the drawn Canvas avatar if GL cannot start.
 */
@Composable
internal fun KayaTriAvatar(
    modifier: Modifier = Modifier,
    state: KayaVoiceState = KayaVoiceState.IDLE,
    level: Float = 0.12f,
    accent: Color = Color(0xFF6FE7FF),
    interactive: Boolean = true,
    onTap: (() -> Unit)? = null,
    scene: KayaSkyScene = KayaSkyScene.SIGN_IN,
) {
    var failed by remember { mutableStateOf(false) }
    var skyView by remember { mutableStateOf<KayaSkyView?>(null) }
    SideEffect {
        skyView?.setVoiceState(state, level)
        if (onTap != null) {
            skyView?.setOnClickListener { onTap() }
        }
    }
    if (failed) {
        KayaTriCanvasAvatar(modifier = modifier, state = state, level = level, accent = accent)
        return
    }
    AndroidView(
        factory = { ctx ->
            KayaSkyView(
                ctx,
                scene = scene,
                listener = object : KayaSkyView.Listener {
                    override fun progress(motion: KayaTriMotion) = Unit
                    override fun failed() { failed = true }
                },
                interactive = interactive
            ).also { sky ->
                if (onTap != null) sky.setOnClickListener { onTap() }
                sky.setVoiceState(state, level)
                skyView = sky
            }
        },
        modifier = modifier.background(Color.Transparent)
    )
}
