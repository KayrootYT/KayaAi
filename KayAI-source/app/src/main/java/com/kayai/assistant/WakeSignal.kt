package com.kayai.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Set by the wake-word service; the UI opens the voice screen and starts listening. */
internal object WakeSignal {
    var requested by mutableStateOf(false)
    fun consume(): Boolean { val r = requested; requested = false; return r }
}
