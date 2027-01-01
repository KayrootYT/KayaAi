package com.kayai.assistant.device

/**
 * Fail-closed geometry checks for screen targets captured from Accessibility.
 * Bounds are Android screen coordinates (not app-local coordinates).
 */
internal object KayaScreenTargetPolicy {
    private const val MIN_EDGE_PX = 8
    private const val MAX_SCREEN_AREA_FRACTION = 0.65f

    fun isSafeTarget(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): Boolean {
        if (screenWidth <= 0 || screenHeight <= 0) return false
        if (left < 0 || top < 0 || right > screenWidth || bottom > screenHeight) return false
        val width = right.toLong() - left
        val height = bottom.toLong() - top
        if (width < MIN_EDGE_PX || height < MIN_EDGE_PX) return false
        val area = width * height
        val screenArea = screenWidth.toLong() * screenHeight
        return area > 0L && area.toDouble() <= screenArea * MAX_SCREEN_AREA_FRACTION
    }
}
