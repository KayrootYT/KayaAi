package com.kayai.assistant.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import com.kayai.assistant.*

@Composable
internal fun ThemePreview(mode: String, modifier: Modifier = Modifier) {
    val isLight = mode == "light"
    val isTransparent = false
    val isAmoled = mode == "amoled"
    val shape = RoundedCornerShape(16.dp)
    val skyTop = when {
        isLight -> Color(0xFFEAF5FF)
        isAmoled -> Color.Black
        else -> Color(0xFF07132E)
    }
    val skyBottom = when {
        isLight -> Color(0xFFBFDDFF)
        isAmoled -> Color(0xFF050505)
        else -> Color(0xFF152C5C)
    }
    val peakColor = when {
        isLight -> Color.White
        isAmoled -> Color(0xFF222222)
        else -> Color(0xFF9DB6E6)
    }
    val hillColor = when {
        isLight -> Color(0xFF9CC8F5)
        isAmoled -> Color(0xFF080808)
        else -> Color(0xFF0F2B4F)
    }
    val lakeColor = when {
        isLight -> Color(0xFF8FD0FF)
        isAmoled -> Color.Black
        else -> Color(0xFF0A1E42)
    }
    val orbColors = if (isLight) listOf(Color(0xFF4FB6FF), Color(0xFF8B6BFF)) else listOf(Color(0xFF7CEBFF), Color(0xFFB45CFF))
    val cardAlpha = if (isLight) 0.62f else if (isAmoled) 0.88f else 0.20f

    Box(modifier.clip(shape).background(Brush.verticalGradient(listOf(skyTop, skyBottom)))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Sun / moon
            drawCircle(
                color = if (isLight) Color(0xFFFFF2C9) else Color(0xFFDFF2FF).copy(alpha = 0.75f),
                radius = w * 0.075f,
                center = Offset(w * 0.24f, h * 0.24f)
            )
            // Far ridge
            val far = Path().apply {
                moveTo(0f, h * 0.62f)
                lineTo(w * 0.22f, h * 0.38f)
                lineTo(w * 0.40f, h * 0.56f)
                lineTo(w * 0.62f, h * 0.30f)
                lineTo(w * 0.86f, h * 0.54f)
                lineTo(w, h * 0.42f)
                lineTo(w, h * 0.7f)
                lineTo(0f, h * 0.7f)
                close()
            }
            drawPath(far, color = peakColor.copy(alpha = if (isTransparent) 0.92f else 0.85f))
            // Green hills
            val hills = Path().apply {
                moveTo(0f, h * 0.72f)
                quadraticTo(w * 0.30f, h * 0.58f, w * 0.62f, h * 0.68f)
                quadraticTo(w * 0.84f, h * 0.74f, w, h * 0.62f)
                lineTo(w, h * 0.86f)
                lineTo(0f, h * 0.86f)
                close()
            }
            drawPath(hills, color = hillColor)
            // Lake
            drawRect(
                brush = Brush.verticalGradient(listOf(lakeColor, lakeColor.copy(alpha = 0.85f))),
                topLeft = Offset(0f, h * 0.80f),
                size = Size(w, h * 0.20f)
            )
            // Water shimmer lines
            for (i in 0 until 3) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.28f),
                    topLeft = Offset(w * (0.14f + i * 0.16f), h * (0.86f + i * 0.035f)),
                    size = Size(w * 0.30f, 1.6f)
                )
            }
        }
        // Mock glass UI card on the right
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .width(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = cardAlpha))
                .border(1.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
                .padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(Modifier.fillMaxWidth(0.8f).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.85f)))
            Box(Modifier.fillMaxWidth(0.55f).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.55f)))
            Box(Modifier.fillMaxWidth(0.7f).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.40f)))
        }
        // Mini glowing orb
        Box(
            Modifier
                .align(Alignment.Center)
                .padding(top = 8.dp)
                .size(30.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(orbColors))
                .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape)
        ) {
            Box(
                Modifier.align(Alignment.Center).size(9.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f))
            )
        }
        // Mini glass dock
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = cardAlpha + 0.12f))
                .border(1.dp, Color.White.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            repeat(4) { i ->
                Box(
                    Modifier.size(if (i == 0) 6.dp else 4.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = if (i == 0) 0.95f else 0.55f))
                )
            }
        }
    }
}
