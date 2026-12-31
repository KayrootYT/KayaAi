package com.kayai.assistant.ui

import androidx.compose.animation.core.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitPointerEventScope
import androidx.compose.foundation.gestures.awaitPointerEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.LocalKayaThemeMode

internal val IosSpring = spring<Float>(dampingRatio = 0.86f, stiffness = 400f)
internal val IosDpSpring = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.86f, stiffness = 420f)
internal val IosColorSpring = spring<Color>(dampingRatio = 0.90f, stiffness = 420f)
internal val IosNavSpec = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.92f, stiffness = 340f)

/**
 * iOS-style press feedback: the whole control softly scales down while touched
 * and springs back on release. Uses the Initial pointer pass without consuming
 * events, so it composes safely with clickable / scrollable parents.
 */
internal fun Modifier.iosPressFeedback(
    enabled: Boolean = true,
    scale: Float = 0.96f
): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(
        targetValue = if (pressed && enabled) scale else 1f,
        animationSpec = IosSpring,
        label = "iosPressScale"
    )
    val a by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.88f else 1f,
        animationSpec = IosSpring,
        label = "iosPressAlpha"
    )
    this
        .graphicsLayer { scaleX = s; scaleY = s; alpha = a }
        .pointerInput(enabled) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.type == PointerEventType.Press) pressed = true
                    else if (ev.type == PointerEventType.Release || ev.type == PointerEventType.Cancel) pressed = false
                }
            }
        }
}

/** iOS UISwitch: green track, white shadowed thumb, spring travel and gentle thumb stretch. */
@Composable
internal fun KayaIosSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isLight = LocalKayaThemeMode.current == "light"
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> if (isLight) Color(0xFFD1D1D6) else Color(0xFF3A3A3C)
            checked -> Color(0xFF34C759)
            else -> if (isLight) Color(0xFFE5E5EA) else Color(0xFF39393D)
        },
        animationSpec = IosColorSpring,
        label = "iosSwitchTrack"
    )
    val travel by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = IosDpSpring,
        label = "iosSwitchTravel"
    )
    var pressed by remember { mutableStateOf(false) }
    val thumbWidth by animateDpAsState(
        targetValue = if (pressed && enabled) 31.dp else 27.dp,
        animationSpec = IosDpSpring,
        label = "iosSwitchThumb"
    )
    Box(
        modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(CircleShape)
            .background(trackColor)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                contentDescription = if (checked) "On" else "Off"
                onClick {
                    if (enabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCheckedChange(!checked)
                    }
                    enabled
                }
            }
            .pointerInput(enabled, checked) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (ev.type == PointerEventType.Press && enabled) {
                            pressed = true
                        } else if (ev.type == PointerEventType.Release || ev.type == PointerEventType.Cancel) {
                            val wasPressed = pressed
                            pressed = false
                            if (wasPressed && enabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCheckedChange(!checked)
                            }
                        }
                    }
                }
            }
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier
                .padding(start = 2.dp + travel)
                .size(width = thumbWidth, height = 28.dp)
                .shadow(
                    3.dp,
                    CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.26f),
                    spotColor = Color.Black.copy(alpha = 0.18f)
                )
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/** iOS-style grouped settings row with icon badge and a native-feeling UISwitch. */
@Composable
internal fun KayaIosToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconColors: List<Color>,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.kayai.assistant.KayaIconBadge(
            icon = icon,
            colors = iconColors,
            size = 38.dp,
            iconSize = 18.dp
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(11.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        KayaIosSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/** iOS segmented control with a sliding selected pill. */
@Composable
internal fun <T> KayaIosSegmentedControl(
    items: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val isLight = LocalKayaThemeMode.current == "light"
    val count = items.size.coerceAtLeast(1)
    val index = items.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val sliding by animateFloatAsState(index.toFloat(), IosSpring, label = "iosSegmentSlide")
    val shape = RoundedCornerShape(13.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(shape)
            .background(if (isLight) Color(0xFFE5E5EA).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.10f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
    ) {
        Box(
            Modifier
                .fillMaxWidth(1f / count)
                .fillMaxHeight()
                .graphicsLayer { translationX = size.width * sliding }
                .padding(3.dp)
                .shadow(3.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black.copy(alpha = 0.22f), spotColor = Color.Black.copy(alpha = 0.14f))
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
        )
        Row(Modifier.fillMaxSize()) {
            items.forEach { (value, label) ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .iosPressFeedback(scale = 0.97f)
                        .clickable { onSelect(value) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        color = if (value == selected) colors.onSurface else colors.onSurfaceVariant,
                        fontWeight = if (value == selected) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
