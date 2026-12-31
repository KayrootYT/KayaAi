package com.kayai.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Latest microphone RMS amplitude (0..1), shared by in-app and background voice
 * sessions so lightweight UI indicators (e.g. the Home dot line) can react to
 * how loudly the user is speaking without owning a microphone of their own.
 */
object KayaVoiceAmplitude {
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    fun publish(value: Float) {
        val next = value.coerceIn(0f, 1f)
        if (_level.value != next) _level.value = next
    }

    fun current(): Float = _level.value
}
