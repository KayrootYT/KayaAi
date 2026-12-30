package com.kayai.assistant

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.voice.KayaVoiceState

/**
 * 3D triangular blob avatar: plays the bundled looping video (res/raw/kaya_blob_3d.mp4,
 * muted) like a video avatar. The loop is fixed animation, so it does not lip-sync to
 * voice state; if playback cannot start it falls back to the drawn hologram avatar.
 */
@Composable
internal fun KayaVideoAvatar(
    modifier: Modifier = Modifier,
    state: KayaVoiceState = KayaVoiceState.IDLE,
    level: Float = 0.12f,
    accent: Color = Color(0xFF6FE7FF),
    male: Boolean = false,
    emotion: KayAiEmotion = KayAiEmotion.NEUTRAL,
) {
    var failed by remember { mutableStateOf(false) }
    val mediaPlayer = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { mediaPlayer.stop() }
            runCatching { mediaPlayer.release() }
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (failed) {
            KayaHologramAvatar(
                state = state,
                level = level,
                accent = accent,
                male = male,
                emotion = emotion,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                runCatching {
                                    mediaPlayer.reset()
                                    mediaPlayer.isLooping = true
                                    mediaPlayer.setVolume(0f, 0f)
                                    mediaPlayer.setOnPreparedListener { it.start() }
                                    mediaPlayer.setOnErrorListener { _, what, extra ->
                                        Log.w("KayaVideoAvatar", "playback failed what=$what extra=$extra")
                                        failed = true
                                        true
                                    }
                                    st.setDefaultBufferSize(VIDEO_W, VIDEO_H)
                                    val afd = ctx.resources.openRawResourceFd(R.raw.kaya_blob_3d)
                                    afd.use {
                                        mediaPlayer.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                                    }
                                    mediaPlayer.setSurface(Surface(st))
                                    mediaPlayer.prepareAsync()
                                }.onFailure {
                                    Log.w("KayaVideoAvatar", "start failed", it)
                                    failed = true
                                }
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                runCatching { mediaPlayer.stop() }
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = Modifier.aspectRatio(VIDEO_W.toFloat() / VIDEO_H.toFloat())
            )
        }
    }
}

private const val VIDEO_W = 720
private const val VIDEO_H = 598
