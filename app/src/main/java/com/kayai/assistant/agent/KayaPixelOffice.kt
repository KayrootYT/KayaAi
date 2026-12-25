package com.kayai.assistant.agent

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.sin

/**
 * Pixel-office visualisation for the Agent Room.
 *
 * Inspired by Pixel Agents (https://pixel-agents.com, MIT License, Copyright
 * (c) 2026 Pablo De Lucca) — the "each agent is a little character at a desk in
 * a tiny office" concept, seated typing/reading poses, speech bubbles and
 * characters walking over to hand work to each other are adapted from that
 * project to native Compose Canvas. No upstream sprite assets are copied:
 * upstream character art derives from the JIK-A-4 Metro City pack, so every
 * Kaya pixel character here is drawn procedurally in code.
 */

/** A handoff walk between two agent desks, played in the office. */
data class KayaWalkAnim(
    val fromId: String,
    val toId: String,
    val startedAtMs: Long,
    val durationMs: Long = 1_900L,
)

private const val OFFICE_W = 340f
private const val OFFICE_H = 212f
private val DESK_COLS = floatArrayOf(46f, 132f, 218f, 304f)
private val DESK_ROWS_TOP = floatArrayOf(56f, 130f)
private const val AISLE_Y = 112f

internal fun kayaDeskCenter(index: Int): Pair<Float, Float> {
    val col = index % 4
    val row = (index / 4).coerceAtMost(1)
    return DESK_COLS[col] to DESK_ROWS_TOP[row]
}

private val SKIN_TONES = listOf(
    Color(0xFFFFDFC4), Color(0xFFF1C27D), Color(0xFFE0AC69),
    Color(0xFFC68642), Color(0xFF8D5524), Color(0xFFFFE0BD),
)
private val HAIR_COLORS = listOf(
    Color(0xFF3A2418), Color(0xFF14100E), Color(0xFF7A4A21),
    Color(0xFFB08D57), Color(0xFF5C2E2E), Color(0xFF20242E),
)

@Composable
internal fun KayaPixelOffice(
    states: Map<String, AgentUiState>,
    walk: KayaWalkAnim?,
    selectedId: String?,
    onAgentTap: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "pixel-office")
    val phase by transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            color = 0xE6FFFFFF.toInt()
        }
    }

    Canvas(
        modifier.pointerInput(KayaAgents.ALL) {
            detectTapGestures { offset ->
                val vx = offset.x / size.width * OFFICE_W
                val vy = offset.y / size.height * OFFICE_H
                var bestId: String? = null
                var bestDist = Float.MAX_VALUE
                KayaAgents.ALL.forEachIndexed { index, agent ->
                    val (cx, top) = kayaDeskCenter(index)
                    val dx = vx - cx
                    val dy = vy - (top + 22f)
                    val d = dx * dx + dy * dy
                    if (d < bestDist) { bestDist = d; bestId = agent.id }
                }
                if (bestDist < 42f * 42f) bestId?.let(onAgentTap)
            }
        }
    ) {
        val px = size.width / OFFICE_W
        fun r(x: Float, y: Float, w: Float, h: Float, c: Color) {
            drawRect(c, Offset(x * px, y * px), Size(w * px, h * px))
        }
        fun rr(x: Float, y: Float, w: Float, h: Float, rad: Float, c: Color) {
            drawRoundRect(c, Offset(x * px, y * px), Size(w * px, h * px), CornerRadius(rad * px))
        }
        fun circ(x: Float, y: Float, rad: Float, c: Color) {
            drawCircle(c, rad * px, Offset(x * px, y * px))
        }
        val frameA = phase < 0.5f
        val now = System.currentTimeMillis()
        val walkProgress = walk?.let {
            ((now - it.startedAtMs).toFloat() / it.durationMs).coerceIn(0f, 1f)
        }

        // ---- Room shell: wall, floor, rug ----
        r(0f, 0f, OFFICE_W, 42f, Color(0xFF26355C))
        r(0f, 40f, OFFICE_W, 4f, Color(0xFF1B2747))
        r(0f, 44f, OFFICE_W, OFFICE_H - 44f, Color(0xFF5B4630))
        val tile = 17f
        var ty = 44f
        var rowAlt = 0
        while (ty < OFFICE_H) {
            var tx = 0f
            var colAlt = rowAlt % 2
            while (tx < OFFICE_W) {
                if (colAlt == 0) r(tx, ty, tile, tile, Color(0xFF655036))
                tx += tile
                colAlt = 1 - colAlt
            }
            ty += tile
            rowAlt++
        }
        rr(10f, 50f, OFFICE_W - 20f, OFFICE_H - 62f, 8f, Color(0xFF6D3448).copy(alpha = 0.45f))
        drawRoundRect(
            Color(0xFFC98A9A).copy(alpha = 0.5f),
            Offset(14f * px, 54f * px),
            Size((OFFICE_W - 28f) * px, (OFFICE_H - 70f) * px),
            CornerRadius(6f * px),
            style = Stroke(1.2f * px),
        )

        // Windows + poster on the back wall
        listOf(28f, 150f, 272f).forEach { wx ->
            rr(wx, 7f, 40f, 27f, 2f, Color(0xFF9FD8EF))
            r(wx + 19f, 7f, 2f, 27f, Color(0xFFEDF6FA))
            r(wx, 19f, 40f, 2f, Color(0xFFEDF6FA))
        }
        rr(196f, 8f, 34f, 26f, 2f, Color(0xFFF4EBD9))
        r(203f, 14f, 20f, 3f, Color(0xFF8A5CFF))
        r(203f, 20f, 14f, 3f, Color(0xFFFF8FB1))
        r(203f, 26f, 17f, 3f, Color(0xFF4BE3A4))

        // corner plants
        fun plant(x: Float, y: Float) {
            r(x - 4f, y + 8f, 8f, 7f, Color(0xFFA15C3B))
            circ(x - 4f, y + 4f, 5f, Color(0xFF3E9B5F))
            circ(x + 4f, y + 4f, 5f, Color(0xFF357F4E))
            circ(x, y, 6f, Color(0xFF47AC6A))
        }
        plant(12f, 52f)
        plant(OFFICE_W - 12f, 52f)
        plant(OFFICE_W - 12f, 196f)

        // ---- Desks (back row first so the front row overlaps naturally) ----
        KayaAgents.ALL.forEachIndexed { index, agent ->
            val (cx, charTop) = kayaDeskCenter(index)
            val state = states[agent.id] ?: AgentUiState()
            val isWalkingAway = walk != null && walk.fromId == agent.id && (walkProgress ?: 1f) < 1f
            val deskY = charTop + 28f
            val agentColor = Color(agent.colorHex)

            // shadow + chair back
            drawOval(
                Color.Black.copy(alpha = 0.22f),
                Offset((cx - 30f) * px, (deskY + 14f) * px),
                Size(60f * px, 8f * px),
            )
            rr(cx - 11f, charTop + 16f, 22f, 20f, 4f, Color(0xFF33415E))

            if (!isWalkingAway) {
                drawPixelCharacter(
                    cx = cx, topY = charTop, u = 1.5f,
                    agentId = agent.id, index = index,
                    shirt = agentColor,
                    pose = poseFor(agent.id, state.status),
                    status = state.status,
                    frameA = frameA,
                    phase = phase,
                    r = ::r, circ = ::circ,
                )
            }

            // desk table + front edge + legs
            r(cx - 31f, deskY, 62f, 11f, Color(0xFFA97C50))
            r(cx - 31f, deskY + 11f, 62f, 4f, Color(0xFF7C5836))
            r(cx - 29f, deskY + 15f, 4f, 7f, Color(0xFF5E4228))
            r(cx + 25f, deskY + 15f, 4f, 7f, Color(0xFF5E4228))

            // monitor with a tiny live screen
            val monX = cx - 27f
            val monY = deskY - 15f
            rr(monX, monY, 21f, 15f, 2f, Color(0xFF141C2E))
            r(monX + 2f, monY + 2f, 17f, 11f, agentColor.copy(alpha = 0.32f))
            if (state.status == KayaRobotStatus.WORKING) {
                val flick = if (frameA) 0f else 3f
                r(monX + 3f, monY + 4f, 11f, 1.6f, Color.White.copy(alpha = 0.85f))
                r(monX + 5f, monY + 7f, 12f - flick, 1.6f, Color.White.copy(alpha = 0.65f))
                r(monX + 4f, monY + 10f, 9f + flick, 1.6f, Color.White.copy(alpha = 0.5f))
            } else {
                r(monX + 3f, monY + 4f, 11f, 1.6f, Color.White.copy(alpha = 0.35f))
                r(monX + 5f, monY + 7f, 9f, 1.6f, Color.White.copy(alpha = 0.25f))
            }
            r(monX + 8f, monY + 15f, 5f, 3f, Color(0xFF141C2E))
            // keyboard + mug + paper
            rr(cx + 1f, deskY + 3f, 20f, 6f, 1f, Color(0xFF232D47))
            r(cx + 3f, deskY + 5f, 16f, 1.4f, Color(0xFF91A4C7).copy(alpha = 0.8f))
            r(cx + 23f, deskY + 2f, 5f, 6f, agentColor)
            r(cx + 20f, deskY + 4f, 7f, 5f, Color(0xFFF1E8D8))

            // status lamp on the desk corner
            val lampColor = when (state.status) {
                KayaRobotStatus.WORKING -> if (frameA) Color(0xFFFFD166) else Color(0xFFB07CFF)
                KayaRobotStatus.DONE -> Color(0xFF4BE3A4)
                KayaRobotStatus.ERROR -> Color(0xFFFF6B7A)
                KayaRobotStatus.IDLE -> Color(0xFF5A6B8C)
            }
            circ(cx + 28f, deskY + 17f, 2.2f, lampColor)

            // speech / status bubble above the character
            if (!isWalkingAway) {
                when (state.status) {
                    KayaRobotStatus.WORKING -> {
                        val bw = 30f; val bh = 16f
                        val bx = cx - bw / 2; val by = charTop - 21f
                        rr(bx, by, bw, bh, 5f, Color(0xFFF7F3E8))
                        val tail = Path().apply {
                            moveTo((cx - 3f) * px, by * px + bh * px)
                            lineTo((cx + 3f) * px, by * px + bh * px)
                            lineTo(cx * px, (by + bh + 5f) * px)
                            close()
                        }
                        drawPath(tail, Color(0xFFF7F3E8))
                        for (i in 0..2) {
                            val dotA = if ((phase * 3f + i * 0.33f) % 1f < 0.5f) 0.95f else 0.35f
                            circ(bx + 9f + i * 7f, by + bh / 2, 2f, Color(0xFF33415E).copy(alpha = dotA))
                        }
                    }
                    KayaRobotStatus.DONE, KayaRobotStatus.ERROR -> {
                        val bw = 18f; val bh = 18f
                        val bx = cx - bw / 2; val by = charTop - 23f
                        rr(bx, by, bw, bh, 6f, Color(0xFFF7F3E8))
                        val tail = Path().apply {
                            moveTo((cx - 3f) * px, by * px + bh * px)
                            lineTo((cx + 3f) * px, by * px + bh * px)
                            lineTo(cx * px, (by + bh + 5f) * px)
                            close()
                        }
                        drawPath(tail, Color(0xFFF7F3E8))
                        if (state.status == KayaRobotStatus.DONE) {
                            drawLine(Color(0xFF1E9E63), Offset((bx + 4f) * px, (by + 9f) * px), Offset((bx + 8f) * px, (by + 13f) * px), 2.2f * px)
                            drawLine(Color(0xFF1E9E63), Offset((bx + 8f) * px, (by + 13f) * px), Offset((bx + 14f) * px, (by + 4f) * px), 2.2f * px)
                        } else {
                            r(cx - 1.1f, by + 4f, 2.2f, 7f, Color(0xFFD93A4E))
                            circ(cx, by + 14f, 1.4f, Color(0xFFD93A4E))
                        }
                    }
                    KayaRobotStatus.IDLE -> Unit
                }
            }

            // name label under the desk
            labelPaint.textSize = 8.5f * px
            drawContext.canvas.nativeCanvas.drawText(
                agent.name.substringBefore(" "),
                cx * px,
                (deskY + 31f) * px,
                labelPaint,
            )

            // selected agent highlight
            if (selectedId == agent.id) {
                val pulse = 0.55f + 0.35f * abs(sin(phase * 6.283f))
                drawRoundRect(
                    Color.White.copy(alpha = pulse),
                    Offset((cx - 37f) * px, (charTop - 27f) * px),
                    Size(74f * px, 86f * px),
                    CornerRadius(8f * px),
                    style = Stroke(1.6f * px),
                )
            }
        }

        // ---- Walking handoff character (on top of everything) ----
        if (walk != null && walkProgress != null && walkProgress < 1f) {
            val fromIndex = KayaAgents.ALL.indexOfFirst { it.id == walk.fromId }
            val toIndex = KayaAgents.ALL.indexOfFirst { it.id == walk.toId }
            if (fromIndex >= 0 && toIndex >= 0) {
                val (fx, fTop) = kayaDeskCenter(fromIndex)
                val (tx, tTop) = kayaDeskCenter(toIndex)
                val fromPos = Offset(fx, fTop + 20f)
                val toPos = Offset(tx, tTop + 20f)
                val pts = listOf(
                    fromPos,
                    Offset(fx, AISLE_Y),
                    Offset(tx, AISLE_Y),
                    toPos,
                )
                val segs = pts.zipWithNext { a, b ->
                    kotlin.math.hypot(b.x - a.x, b.y - a.y)
                }
                val total = segs.sum().coerceAtLeast(0.01f)
                var remaining = total * walkProgress
                var pos = pts.last()
                for (i in segs.indices) {
                    if (remaining <= segs[i]) {
                        val t = if (segs[i] < 0.01f) 0f else remaining / segs[i]
                        pos = Offset(
                            pts[i].x + (pts[i + 1].x - pts[i].x) * t,
                            pts[i].y + (pts[i + 1].y - pts[i].y) * t,
                        )
                        break
                    }
                    remaining -= segs[i]
                }
                val bob = sin(phase * 12.566f) * 1.2f
                val agent = KayaAgents.byId(walk.fromId)
                val idx = fromIndex
                drawPixelCharacter(
                    cx = pos.x, topY = pos.y - 19f + bob, u = 1.5f,
                    agentId = agent.id, index = idx,
                    shirt = Color(agent.colorHex),
                    pose = KayaCharPose.WALK,
                    status = KayaRobotStatus.WORKING,
                    frameA = frameA,
                    phase = phase,
                    r = ::r, circ = ::circ,
                )
                // the envelope being handed over
                r(pos.x + 7f, pos.y - 4f + bob, 9f, 6f, Color(0xFFF7F3E8))
                r(pos.x + 7f, pos.y - 4f + bob, 9f, 1.6f, Color(0xFFD8C9A8))
            }
        }
    }
}

private enum class KayaCharPose { TYPE, READ, IDLE, WALK }

private fun poseFor(agentId: String, status: KayaRobotStatus): KayaCharPose = when (status) {
    KayaRobotStatus.WORKING -> when (agentId) {
        KayaAgents.RESEARCH.id, KayaAgents.VISION.id, KayaAgents.MEMORY.id -> KayaCharPose.READ
        else -> KayaCharPose.TYPE
    }
    else -> KayaCharPose.IDLE
}

private fun drawPixelCharacter(
    cx: Float,
    topY: Float,
    u: Float,
    agentId: String,
    index: Int,
    shirt: Color,
    pose: KayaCharPose,
    status: KayaRobotStatus,
    frameA: Boolean,
    phase: Float,
    r: (Float, Float, Float, Float, Color) -> Unit,
    circ: (Float, Float, Float, Color) -> Unit,
) {
    val skin = SKIN_TONES[((index % SKIN_TONES.size) + SKIN_TONES.size) % SKIN_TONES.size]
    val hair = HAIR_COLORS[((index * 2 + 1) % HAIR_COLORS.size + HAIR_COLORS.size) % HAIR_COLORS.size]
    val pants = Color(0xFF2E3A55)
    val dark = Color(0xFF1E2436)
    fun px(x: Float, y: Float, w: Float, h: Float, c: Color) = r(cx + x * u, topY + y * u, w * u, h * u, c)
    fun pcirc(x: Float, y: Float, rad: Float, c: Color) = circ(cx + x * u, topY + y * u, rad * u, c)

    val walking = pose == KayaCharPose.WALK
    val stride = if (frameA) 1.4f else -1.4f

    // legs (walking full body; seated legs are hidden behind the desk)
    if (walking) {
        px(-4f + stride * 0.6f, 16f, 3f, 6f, pants)
        px(1f - stride * 0.6f, 16f, 3f, 6f, pants)
        px(-4f + stride * 0.6f, 22f, 3.6f, 1.4f, dark)
        px(1f - stride * 0.6f, 22f, 3.6f, 1.4f, dark)
    }

    // torso / shirt
    px(-5f, 9f, 10f, 8f, shirt)
    px(-5f, 9f, 10f, 1.4f, Color.White.copy(alpha = 0.18f))

    // arms by pose
    when (pose) {
        KayaCharPose.TYPE -> {
            // sleeves + forearms to the keyboard, alternating as they type
            px(-7f, 9f, 2.4f, 4f, shirt)
            px(4.6f, 9f, 2.4f, 4f, shirt)
            val lh = if (frameA) 15.5f else 16.5f
            val rh = if (frameA) 16.5f else 15.5f
            px(-6f, 13f, 2.2f, lh - 13f, skin)
            px(3.8f, 13f, 2.2f, rh - 13f, skin)
            px(-6.5f, lh, 3f, 1.2f, skin)
            px(3.3f, rh, 3f, 1.2f, skin)
        }
        KayaCharPose.READ -> {
            px(-7f, 9f, 2.4f, 4f, shirt)
            px(4.6f, 9f, 2.4f, 4f, shirt)
            px(-5.5f, 12f, 2f, 3f, skin)
            px(3.5f, 12f, 2f, 3f, skin)
            // open book / document in front
            px(-5f, 11f, 10f, 6f, Color(0xFFF7F3E8))
            px(0f - 0.4f, 11f, 0.8f, 6f, Color(0xFFCFC4AC))
            px(-4f, 12.5f, 3f, 1.1f, Color(0xFF8FA3C7))
            px(-4f, 14.5f, 3f, 1.1f, Color(0xFF8FA3C7))
            px(1.4f, 12.5f, 3f, 1.1f, Color(0xFF8FA3C7))
            px(1.4f, 14.5f, 3f, 1.1f, Color(0xFF8FA3C7))
        }
        KayaCharPose.WALK -> {
            val swing = stride * 0.7f
            px(-7f + swing, 9f, 2.4f, 5f, shirt)
            px(-7f + swing, 14f, 2.2f, 2.4f, skin)
            px(4.6f - swing, 9f, 2.4f, 5f, shirt)
            px(4.6f - swing, 14f, 2.2f, 2.4f, skin)
        }
        KayaCharPose.IDLE -> {
            if (status == KayaRobotStatus.DONE) {
                // one arm raised in a small wave/celebration
                px(-7f, 9f, 2.4f, 5f, shirt)
                px(-7f, 14f, 2.2f, 2f, skin)
                val wave = if (frameA) 0f else -1f
                px(4.6f, 6f + wave, 2.4f, 5f, shirt)
                px(4.6f, 4.4f + wave, 2.2f, 2f, skin)
            } else {
                px(-7f, 9f, 2.4f, 6f, shirt)
                px(4.6f, 9f, 2.4f, 6f, shirt)
                px(-7f, 15f, 2.2f, 2f, skin)
                px(4.6f, 15f, 2.2f, 2f, skin)
            }
        }
    }

    // neck + head
    px(-1.4f, 8f, 2.8f, 1.6f, skin)
    px(-4.5f, 1f, 9f, 7.4f, skin)
    // ears
    px(-5.2f, 4f, 0.9f, 2f, skin)
    px(4.3f, 4f, 0.9f, 2f, skin)
    // hair styles by agent index
    when (index % 4) {
        0 -> { // cap of hair
            px(-4.8f, 0f, 9.6f, 2.2f, hair)
            px(-4.8f, 2.2f, 1.2f, 2f, hair)
            px(3.6f, 2.2f, 1.2f, 2f, hair)
        }
        1 -> { // bun
            px(-4.8f, 0.6f, 9.6f, 1.8f, hair)
            px(-4.8f, 2.4f, 1.2f, 2.4f, hair)
            px(3.6f, 2.4f, 1.2f, 2.4f, hair)
            pcirc(3.6f, 0f, 1.8f, hair)
        }
        2 -> { // spiky
            px(-4.8f, 1f, 9.6f, 1.6f, hair)
            px(-4f, 0f, 1.4f, 1.2f, hair)
            px(-1f, -0.4f, 1.4f, 1.6f, hair)
            px(2f, 0f, 1.4f, 1.2f, hair)
        }
        else -> { // long sides
            px(-4.8f, 0.4f, 9.6f, 2f, hair)
            px(-5.1f, 2.4f, 1.6f, 6f, hair)
            px(3.5f, 2.4f, 1.6f, 6f, hair)
        }
    }
    // eyes (blink when idle)
    val blink = status == KayaRobotStatus.IDLE && (phase * 3f) % 1f < 0.07f
    if (blink) {
        px(-3f, 4.6f, 1.8f, 0.5f, dark)
        px(1.2f, 4.6f, 1.8f, 0.5f, dark)
    } else {
        px(-2.8f, 4.2f, 1.1f, 1.5f, dark)
        px(1.7f, 4.2f, 1.1f, 1.5f, dark)
        px(-2.5f, 4.4f, 0.4f, 0.4f, Color.White)
        px(2f, 4.4f, 0.4f, 0.4f, Color.White)
    }
    // glasses for the reading agents
    if (agentId == KayaAgents.RESEARCH.id || agentId == KayaAgents.MEMORY.id) {
        px(-3.4f, 3.8f, 2.3f, 0.5f, dark)
        px(1.1f, 3.8f, 2.3f, 0.5f, dark)
        px(-3.4f, 5.8f, 2.3f, 0.5f, dark)
        px(1.1f, 5.8f, 2.3f, 0.5f, dark)
    }
    // headset for the voice agent
    if (agentId == KayaAgents.VOICE.id) {
        px(-5.2f, 0.8f, 10.4f, 1f, dark)
        px(-5.4f, 3.4f, 1.6f, 2.6f, dark)
        px(3.8f, 3.4f, 1.6f, 2.6f, dark)
        px(3.2f, 6.4f, 1.4f, 1f, dark)
    }
    // blush
    px(-4.2f, 5.6f, 1.4f, 0.9f, Color(0xFFFF9DB0).copy(alpha = 0.55f))
    px(2.8f, 5.6f, 1.4f, 0.9f, Color(0xFFFF9DB0).copy(alpha = 0.55f))
    // mouth by status
    when (status) {
        KayaRobotStatus.WORKING -> px(-1f, 6.8f, 2f, 1.1f, Color(0xFF7A3049))
        KayaRobotStatus.DONE -> {
            px(-2f, 6.7f, 1.2f, 0.9f, dark)
            px(-0.8f, 7.3f, 1.6f, 0.9f, dark)
            px(0.8f, 6.7f, 1.2f, 0.9f, dark)
        }
        KayaRobotStatus.ERROR -> px(-1.4f, 7.2f, 2.8f, 0.8f, dark)
        KayaRobotStatus.IDLE -> px(-1.2f, 7f, 2.4f, 0.7f, dark)
    }
}
