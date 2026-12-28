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
import kotlin.math.hypot
import kotlin.math.sin

/**
 * KayaAI Room visualisation for the Agent Room.
 *
 * Inspired by Pixel Agents (https://pixel-agents.com, MIT License, Copyright
 * (c) 2026 Pablo De Lucca) — the "each agent is a little character at a desk in
 * a tiny office" concept, seated typing/reading poses, speech bubbles and
 * characters walking over to hand work to each other are adapted from that
 * project to native Compose Canvas. No upstream sprite assets are copied:
 * upstream character art derives from the JIK-A-4 Metro City pack, so every
 * Kaya pixel character here is drawn procedurally in code.
 *
 * Kaya's office is organised by hierarchy as connected themed rooms — the
 * Manager Cabin (Aarav, the Manager, on top) and Training Lab (Guru, the Trainer) sit above
 * Command (Planner), Library (Research + Memory), Vision Studio (Vision),
 * Sound Booth (Voice), Device Lab (Device + Apps) and Banking Vault (Banking),
 * all opening into the central Meeting Room, where the agents gather mid-task
 * to report what
 * they did, agree the next plan and pick sudhaar/improvements.
 */

/** One walking animation in the office: desk-to-desk, desk-to-meeting, or back. */
data class KayaWalkAnim(
    val fromId: String,
    val toId: String,
    val startedAtMs: Long,
    val durationMs: Long = 1_900L,
    val toMeeting: Boolean = false,
    val fromMeeting: Boolean = false,
    val delayMs: Long = 0L,
)

private const val OFFICE_W = 340f
private const val OFFICE_H = 408f

// Agent order matches KayaAgents.ALL (16 agents):
// Planner, Research, Browser, Device, Vision, Memory, Banking, Apps, Voice, Manager, Trainer, Free1..Free5
private val SEAT_X = floatArrayOf(30f, 32f, 82f, 48f, 170f, 76f, 254f, 112f, 283f, 170f, 283f, 40f, 104f, 168f, 232f, 296f)
private val SEAT_TOP = floatArrayOf(22f, 108f, 22f, 262f, 108f, 108f, 262f, 262f, 108f, 22f, 22f, 336f, 336f, 336f, 336f, 336f)
private val DESK_HALF = floatArrayOf(20f, 20f, 20f, 20f, 30f, 20f, 30f, 20f, 30f, 30f, 30f, 20f, 20f, 20f, 20f, 20f)
private val AGENT_ROOM = intArrayOf(0, 3, 0, 7, 4, 3, 8, 7, 5, 1, 2, 9, 9, 9, 9, 9)
private val AGENT_ROW = intArrayOf(0, 1, 0, 2, 1, 1, 2, 2, 1, 0, 0, 3, 3, 3, 3, 3)
private val ROOM_CENTER_X = floatArrayOf(57f, 57f, 57f, 86f, 170f, 57f, 254f, 86f, 283f, 170f, 283f, 170f, 170f, 170f, 170f, 170f)
private val MEET_TOP_X = floatArrayOf(84f, 116f, 148f, 180f, 212f, 244f, 276f, 308f)
private val MEET_BOT_X = floatArrayOf(84f, 116f, 148f, 180f, 212f, 244f, 276f, 308f)
private const val MEET_TOP_Y = 182f
private const val MEET_BOT_Y = 232f

private fun deskPos(index: Int): Offset = Offset(SEAT_X[index], SEAT_TOP[index] + 20f)

private fun meetingSeatTop(index: Int): Float = if (index < 8) MEET_TOP_Y else MEET_BOT_Y

private fun meetingSeatPos(index: Int): Offset =
    if (index < 8) Offset(MEET_TOP_X[index], MEET_TOP_Y + 16f)
    else Offset(MEET_BOT_X[index - 8], MEET_BOT_Y + 16f)

/** Doorway of the agent's room on the side the walker is heading to. */
private fun doorPoint(index: Int, towardAbove: Boolean): Offset {
    val y = when (AGENT_ROW[index]) {
        0 -> 86f
        2 -> if (towardAbove) 252f else 328f
        3 -> 336f
        else -> if (towardAbove) 90f else 170f
    }
    return Offset(ROOM_CENTER_X[index], y)
}

private data class KayaRoomRect(
    val x: Float, val y: Float, val w: Float, val h: Float,
    val name: String, val wall: Color, val floor: Color,
)

private val ROOMS = listOf(
    KayaRoomRect(4f, 6f, 106f, 80f, "COMMAND", Color(0xFF2C4A7C), Color(0xFF7D7468)),
    KayaRoomRect(114f, 6f, 112f, 80f, "MANAGER CABIN", Color(0xFF7A5A1E), Color(0xFF6E5C3E)),
    KayaRoomRect(230f, 6f, 106f, 80f, "TRAINING LAB", Color(0xFF14524A), Color(0xFF4E6E62)),
    KayaRoomRect(4f, 90f, 106f, 80f, "LIBRARY", Color(0xFF5A4632), Color(0xFF77683F)),
    KayaRoomRect(114f, 90f, 112f, 80f, "VISION STUDIO", Color(0xFF2F5A5A), Color(0xFF4E7268)),
    KayaRoomRect(230f, 90f, 106f, 80f, "SOUND BOOTH", Color(0xFF463068), Color(0xFF65507E)),
    KayaRoomRect(4f, 174f, 332f, 74f, "MEETING ROOM", Color(0xFF7A3B4D), Color(0xFFA9714B)),
    KayaRoomRect(4f, 252f, 164f, 76f, "DEVICE LAB", Color(0xFF3A5A3A), Color(0xFF5A6E4E)),
    KayaRoomRect(172f, 252f, 164f, 76f, "BANKING VAULT", Color(0xFF6B5320), Color(0xFF77683F)),
    KayaRoomRect(4f, 336f, 332f, 68f, "FREE ZONE - koi fixed task nahi", Color(0xFF2A5A3A), Color(0xFF6E8A4E)),
)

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
    walks: List<KayaWalkAnim>,
    meetingAttendees: Set<String>,
    selectedId: String?,
    onAgentTap: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "kayai-room")
    val phase by transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    // Read in composition (not only inside Canvas draw) so every frame
    // recomposes this office and the Canvas redraws - typing arms, bubbles,
    // lamps and walkers must visibly move, never freeze on one frame.
    val phaseNow = phase
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            color = 0xE6FFFFFF.toInt()
        }
    }
    val signPaint = remember {
        Paint().apply {
            isAntiAlias = true
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.LEFT
            color = 0xCFE8EEF9.toInt()
        }
    }

    Canvas(
        modifier.pointerInput(KayaAgents.ALL, meetingAttendees) {
            detectTapGestures { offset ->
                if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                val vx = offset.x / size.width * OFFICE_W
                val vy = offset.y / size.height * OFFICE_H
                var bestId: String? = null
                var bestDist = Float.MAX_VALUE
                KayaAgents.ALL.forEachIndexed { index, agent ->
                    val desk = deskPos(index)
                    val candidates = mutableListOf(desk)
                    if (agent.id in meetingAttendees) candidates += meetingSeatPos(index)
                    candidates.forEach { point ->
                        val dx = vx - point.x
                        val dy = vy - point.y
                        val dist = dx * dx + dy * dy
                        if (dist < bestDist) { bestDist = dist; bestId = agent.id }
                    }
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
        val frameA = phaseNow < 0.5f
        val now = System.currentTimeMillis()
        fun walkProgress(walk: KayaWalkAnim): Float =
            ((now - walk.startedAtMs - walk.delayMs).toFloat() / walk.durationMs).coerceIn(0f, 1f)
        fun isWalkingAway(agentId: String): Boolean =
            walks.any { it.fromId == agentId && walkProgress(it) < 1f }

        // ---- Rooms shell ----
        ROOMS.forEach { room ->
            rr(room.x, room.y, room.w, room.h, 6f, room.floor)
            // top wall band
            rr(room.x, room.y, room.w, 14f, 6f, room.wall)
            r(room.x, room.y + 10f, room.w, 4f, room.wall)
            drawRoundRect(
                Color(0xFF10182E).copy(alpha = 0.65f),
                Offset(room.x * px, room.y * px),
                Size(room.w * px, room.h * px),
                CornerRadius(6f * px),
                style = Stroke(1.4f * px),
            )

        }
        // doors between stacked room rows (gaps at y86-90, y170-174, y248-252)
        listOf(57f, 170f, 283f).forEach { doorX ->
            rr(doorX - 10f, 84f, 20f, 10f, 2f, Color(0xFF8A6A42))
            rr(doorX - 10f, 87f, 20f, 7f, 2f, Color(0xFF141C2E))
            circ(doorX + 6f, 90f, 1.1f, Color(0xFFFFD166))
            rr(doorX - 10f, 168f, 20f, 10f, 2f, Color(0xFF8A6A42))
            rr(doorX - 10f, 171f, 20f, 7f, 2f, Color(0xFF141C2E))
            circ(doorX + 6f, 174f, 1.1f, Color(0xFFFFD166))
        }
        listOf(86f, 254f).forEach { doorX ->
            rr(doorX - 10f, 246f, 20f, 10f, 2f, Color(0xFF8A6A42))
            rr(doorX - 10f, 249f, 20f, 7f, 2f, Color(0xFF141C2E))
            circ(doorX + 6f, 252f, 1.1f, Color(0xFFFFD166))
        }
        // side doors between neighbouring rooms in the same row
        listOf(112f, 228f).forEach { doorX ->
            rr(doorX - 3f, 38f, 6f, 14f, 2f, Color(0xFF8A6A42))
            rr(doorX - 3f, 122f, 6f, 14f, 2f, Color(0xFF8A6A42))
        }
        rr(167f, 284f, 6f, 14f, 2f, Color(0xFF8A6A42))
        rr(160f, 330f, 20f, 10f, 2f, Color(0xFF8A6A42))
        rr(160f, 333f, 20f, 7f, 2f, Color(0xFF141C2E))
        circ(166f, 336f, 1.1f, Color(0xFFFFD166))

        // room decorations
        // Library bookshelf (left wall)
        r(8f, 118f, 11f, 46f, Color(0xFF5A3D22))
        val bookCols = listOf(Color(0xFF8A5CFF), Color(0xFFFF8FB1), Color(0xFF4BE3A4), Color(0xFF5DA9FF), Color(0xFFFFD166))
        for (row in 0..2) {
            for (col in 0..2) {
                r(10f + col * 3f, 122f + row * 14f, 2.2f, 10f, bookCols[(row * 3 + col) % bookCols.size])
            }
            r(9f, 133f + row * 14f, 9f, 1.6f, Color(0xFF7A5A34))
        }
        // Vision easel (right side of Vision Studio)
        r(214f, 120f, 2f, 20f, Color(0xFF8A6A42))
        rr(204f, 122f, 20f, 16f, 1f, Color(0xFFF4EBD9))
        circ(210f, 128f, 2.6f, Color(0xFF5DA9FF))
        circ(218f, 132f, 2.2f, Color(0xFFFF8FB1))
        // Command board with pins
        rr(12f, 22f, 24f, 15f, 1f, Color(0xFFD9E4F2))
        circ(17f, 27f, 1.4f, Color(0xFFE5484D)); circ(24f, 30f, 1.4f, Color(0xFF2E8BFF)); circ(31f, 26f, 1.4f, Color(0xFF1E9E63))
        // Manager cabin: report board + wall clock
        rr(122f, 22f, 30f, 18f, 1f, Color(0xFFF4EBD9))
        r(126f, 27f, 22f, 2f, Color(0xFF8FA3C7)); r(126f, 31f, 16f, 2f, Color(0xFF8FA3C7)); r(126f, 35f, 19f, 2f, Color(0xFF8FA3C7))
        circ(208f, 32f, 7f, Color(0xFFE8EEF9))
        r(207f, 28f, 1.6f, 4f, Color(0xFF33415E)); r(207f, 32f, 4f, 1.6f, Color(0xFF33415E))
        // Training Lab: progress chart board
        rr(240f, 22f, 28f, 19f, 1f, Color(0xFFD9F2E4))
        r(244f, 34f, 4f, 5f, Color(0xFF00C2A8)); r(250f, 30f, 4f, 9f, Color(0xFF00C2A8)); r(256f, 26f, 4f, 13f, Color(0xFF1E9E63))
        r(244f, 24f, 20f, 1.6f, Color(0xFF14524A))
        // Device Lab server rack with blinking lights
        rr(9f, 260f, 13f, 34f, 2f, Color(0xFF1E2436))
        for (i in 0..4) {
            val on = (i % 2 == 0) == frameA
            circ(13f, 266f + i * 6f, 1.3f, if (on) Color(0xFF4BE3A4) else Color(0xFF2A6B4A))
            circ(18f, 266f + i * 6f, 1.3f, if (on) Color(0xFFFFD166) else Color(0xFF6B5A2A))
        }
        // Banking vault door (right wall)
        circ(318f, 290f, 13f, Color(0xFF8A6A20))
        circ(318f, 290f, 9f, Color(0xFFB08D2E))
        circ(318f, 290f, 2f, Color(0xFF5E4A10))
        r(317f, 282f, 2f, 8f, Color(0xFF5E4A10))
        // Sound booth equalizer bars
        for (i in 0..4) {
            val hgt = 6f + abs(sin(phaseNow * 6.283f + i * 1.1f)) * 14f
            r(306f + i * 5f, 156f - hgt, 3f, hgt, Color(0xFFC59BFF))
        }
        r(304f, 156f, 26f, 2f, Color(0xFF2A1E47))
        // Free Zone: bench + play balls in the gaps between free desks
        rr(140f, 388f, 44f, 8f, 3f, Color(0xFF8A6A42))
        r(146f, 396f, 4f, 6f, Color(0xFF5E4228))
        r(174f, 396f, 4f, 6f, Color(0xFF5E4228))
        circ(72f, 392f, 5f, Color(0xFFFF4FD8))
        circ(136f, 392f, 5f, Color(0xFFB6FF3C))
        circ(200f, 392f, 5f, Color(0xFFFF3C5F))
        circ(264f, 392f, 5f, Color(0xFFEAF6FF))
        // plants in the hall corners
        fun plant(x: Float, y: Float) {
            r(x - 4f, y + 8f, 8f, 7f, Color(0xFFA15C3B))
            circ(x - 4f, y + 4f, 5f, Color(0xFF3E9B5F))
            circ(x + 4f, y + 4f, 5f, Color(0xFF357F4E))
            circ(x, y, 6f, Color(0xFF47AC6A))
        }
        plant(14f, 188f)
        plant(326f, 188f)
        plant(14f, 234f)
        plant(326f, 234f)

        // ---- Desks in their rooms ----
        KayaAgents.ALL.forEachIndexed { index, agent ->
            val cx = SEAT_X[index]
            val charTop = SEAT_TOP[index]
            val deskHalf = DESK_HALF[index]
            val state = states[agent.id] ?: AgentUiState()
            val inMeeting = agent.id in meetingAttendees
            val deskY = charTop + 34f
            val agentColor = Color(agent.colorHex)

            drawOval(
                Color.Black.copy(alpha = 0.22f),
                Offset((cx - deskHalf) * px, (deskY + 14f) * px),
                Size(deskHalf * 2f * px, 8f * px),
            )
            rr(cx - 13f, charTop + 18f, 26f, 24f, 5f, Color(0xFF33415E))

            if (!inMeeting && !isWalkingAway(agent.id)) {
                drawPixelCharacter(
                    cx = cx, topY = charTop, u = 1.9f,
                    agentId = agent.id, index = index,
                    shirt = agentColor,
                    pose = poseFor(agent.id, state.status),
                    status = state.status,
                    frameA = frameA,
                    phase = phaseNow,
                    r = ::r, circ = ::circ,
                )
            }

            r(cx - deskHalf, deskY, deskHalf * 2f, 11f, Color(0xFFA97C50))
            r(cx - deskHalf, deskY + 11f, deskHalf * 2f, 4f, Color(0xFF7C5836))
            r(cx - deskHalf + 2f, deskY + 15f, 4f, 7f, Color(0xFF5E4228))
            r(cx + deskHalf - 6f, deskY + 15f, 4f, 7f, Color(0xFF5E4228))

            val monX = cx - deskHalf + 3f
            val monY = deskY + 1f
            val monW = minOf(21f, deskHalf * 2f - 14f).coerceAtLeast(14f)
            // Back of a pale desktop monitor (reference-office style): we see its
            // light shell with the agent-colour stripe; the green power dot
            // blinks while this agent is actually working.
            rr(monX, monY, monW, 11f, 2f, Color(0xFFE9E4D8))
            rr(monX + 1.5f, monY + 1.5f, monW - 3f, 8f, 1.5f, Color(0xFFD8D2C2))
            r(monX + 3f, monY + 3f, (monW - 14f).coerceAtLeast(4f), 2.2f, agentColor)
            val powerOn = state.status == KayaRobotStatus.WORKING && frameA
            r(monX + monW - 5.5f, monY + 7f, 2.4f, 2.4f, if (powerOn) Color(0xFF1E9E63) else Color(0xFF9A9584))
            r(monX + monW / 2f - 2.5f, monY - 2f, 5f, 2.5f, Color(0xFFB9B2A0))
            val kbX = cx + 1f
            val kbW = (deskHalf - 5f).coerceAtLeast(10f)
            rr(kbX, deskY + 3f, kbW, 6f, 1f, Color(0xFF232D47))
            r(kbX + 2f, deskY + 5f, kbW - 4f, 1.4f, Color(0xFF91A4C7).copy(alpha = 0.8f))
            r(cx + deskHalf - 8f, deskY + 2f, 5f, 6f, agentColor)
            r(cx + deskHalf - 13f, deskY + 4f, 6f, 5f, Color(0xFFF1E8D8))

            val lampColor = when (state.status) {
                KayaRobotStatus.WORKING -> if (frameA) Color(0xFFFFD166) else Color(0xFFB07CFF)
                KayaRobotStatus.DONE -> Color(0xFF4BE3A4)
                KayaRobotStatus.ERROR -> Color(0xFFFF6B7A)
                KayaRobotStatus.IDLE -> Color(0xFF5A6B8C)
            }
            circ(cx + deskHalf - 2f, deskY + 17f, 2.2f, lampColor)

            // speech bubble at desk
            if (!inMeeting && !isWalkingAway(agent.id)) {
                when (state.status) {
                    KayaRobotStatus.WORKING -> {
                        val bw = 30f; val bh = 16f
                        val bx = cx - bw / 2; val by = charTop - 13f
                        rr(bx, by, bw, bh, 5f, Color(0xFFF7F3E8))
                        val tail = Path().apply {
                            moveTo((cx - 3f) * px, by * px + bh * px)
                            lineTo((cx + 3f) * px, by * px + bh * px)
                            lineTo(cx * px, (by + bh + 5f) * px)
                            close()
                        }
                        drawPath(tail, Color(0xFFF7F3E8))
                        for (i in 0..2) {
                            val dotA = if ((phaseNow * 3f + i * 0.33f) % 1f < 0.5f) 0.95f else 0.35f
                            circ(bx + 9f + i * 7f, by + bh / 2, 2f, Color(0xFF33415E).copy(alpha = dotA))
                        }
                    }
                    KayaRobotStatus.DONE, KayaRobotStatus.ERROR -> {
                        val bw = 18f; val bh = 18f
                        val bx = cx - bw / 2; val by = charTop - 15f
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

            labelPaint.textSize = 8.5f * px
            drawContext.canvas.nativeCanvas.drawText(
                agent.name.substringBefore(" "),
                cx * px,
                (deskY + 31f) * px,
                labelPaint,
            )

            if (selectedId == agent.id) {
                val pulse = 0.55f + 0.35f * abs(sin(phaseNow * 6.283f))
                if (inMeeting) {
                    val seatX = if (index < 8) MEET_TOP_X[index] else MEET_BOT_X[index - 8]
                    val seatTop = meetingSeatTop(index)
                    drawRoundRect(
                        Color.White.copy(alpha = pulse),
                        Offset((seatX - 16f) * px, (seatTop - 26f) * px),
                        Size(32f * px, 62f * px),
                        CornerRadius(8f * px),
                        style = Stroke(1.6f * px),
                    )
                } else {
                    drawRoundRect(
                        Color.White.copy(alpha = pulse),
                        Offset((cx - deskHalf - 6f) * px, (charTop - 19f) * px),
                        Size((deskHalf + 6f) * 2f * px, 82f * px),
                        CornerRadius(8f * px),
                        style = Stroke(1.6f * px),
                    )
                }
            }
        }

        // Room signs redrawn on top of desks/bubbles so labels stay readable.
        signPaint.textSize = 8f * px
        ROOMS.forEach { room ->
            drawContext.canvas.nativeCanvas.drawText(
                room.name, (room.x + 8f) * px, (room.y + 11f) * px, signPaint,
            )
        }

        // ---- Meeting Room table + seated attendees ----
        if (meetingAttendees.isNotEmpty()) {
            val attendeeIndices = KayaAgents.ALL.mapIndexedNotNull { index, agent ->
                if (agent.id in meetingAttendees) index else null
            }
            val speakerIndex = if (attendeeIndices.isEmpty()) -1
                else attendeeIndices[((now / 1500L) % attendeeIndices.size).toInt()]
            fun stillWalking(agentId: String): Boolean =
                walks.any { it.fromId == agentId && it.toMeeting && walkProgress(it) < 1f }

            // chairs
            attendeeIndices.forEach { index ->
                val seatX = if (index < 8) MEET_TOP_X[index] else MEET_BOT_X[index - 8]
                val chairY = if (index < 8) meetingSeatTop(index) - 4f else meetingSeatTop(index) + 30f
                rr(seatX - 10f, chairY, 20f, 9f, 3f, Color(0xFF33415E))
            }
            // top-side attendees (behind the table)
            attendeeIndices.filter { it < 8 && !stillWalking(KayaAgents.ALL[it].id) }.forEach { index ->
                val agent = KayaAgents.ALL[index]
                drawPixelCharacter(
                    cx = MEET_TOP_X[index], topY = MEET_TOP_Y, u = 1.55f,
                    agentId = agent.id, index = index,
                    shirt = Color(agent.colorHex),
                    pose = when {
                        index == speakerIndex -> KayaCharPose.TYPE
                        agent.id == KayaAgents.PLANNER.id -> KayaCharPose.READ
                        else -> KayaCharPose.IDLE
                    },
                    status = if (index == speakerIndex) KayaRobotStatus.WORKING else KayaRobotStatus.IDLE,
                    frameA = frameA, phase = phaseNow, r = ::r, circ = ::circ,
                )
            }
            // table
            drawOval(Color.Black.copy(alpha = 0.22f), Offset(52f * px, 228f * px), Size(232f * px, 10f * px))
            rr(56f, 206f, 228f, 24f, 4f, Color(0xFF8A5A38))
            r(56f, 226f, 228f, 5f, Color(0xFF654226))
            r(70f, 215f, 200f, 6f, Color(0xFF7A3B4D))
            attendeeIndices.forEach { index ->
                val seatX = if (index < 8) MEET_TOP_X[index] else MEET_BOT_X[index - 8]
                r(seatX - 6f, 211f, 10f, 7f, Color(0xFFF1E8D8))
                r(seatX + 10f, 213f, 4f, 5f, Color(KayaAgents.ALL[index].colorHex))
            }
            // bottom-side attendees (in front of the table)
            attendeeIndices.filter { it >= 8 && !stillWalking(KayaAgents.ALL[it].id) }.forEach { index ->
                val agent = KayaAgents.ALL[index]
                drawPixelCharacter(
                    cx = MEET_BOT_X[index - 8], topY = MEET_BOT_Y, u = 1.55f,
                    agentId = agent.id, index = index,
                    shirt = Color(agent.colorHex),
                    pose = when {
                        index == speakerIndex -> KayaCharPose.TYPE
                        agent.id == KayaAgents.PLANNER.id -> KayaCharPose.READ
                        else -> KayaCharPose.IDLE
                    },
                    status = if (index == speakerIndex) KayaRobotStatus.WORKING else KayaRobotStatus.IDLE,
                    frameA = frameA, phase = phaseNow, r = ::r, circ = ::circ,
                )
            }
            // speaker bubble (rotates through attendees like a real discussion)
            if (speakerIndex >= 0 && !stillWalking(KayaAgents.ALL[speakerIndex].id)) {
                val seatX = if (speakerIndex < 8) MEET_TOP_X[speakerIndex] else MEET_BOT_X[speakerIndex - 8]
                val seatTop = meetingSeatTop(speakerIndex)
                val bw = 28f; val bh = 13f
                val bx = seatX - bw / 2; val by = seatTop - 16f
                rr(bx, by, bw, bh, 5f, Color(0xFFF7F3E8))
                for (i in 0..2) {
                    val dotA = if ((phaseNow * 3f + i * 0.33f) % 1f < 0.5f) 0.95f else 0.35f
                    circ(bx + 8f + i * 6.5f, by + bh / 2, 1.8f, Color(0xFF33415E).copy(alpha = dotA))
                }
            }
        }

        // ---- Walking characters through doors/corridors (on top) ----
        walks.forEach { walk ->
            val progress = walkProgress(walk)
            if (progress >= 1f) return@forEach
            val fromIndex = KayaAgents.ALL.indexOfFirst { it.id == walk.fromId }
            val toIndex = KayaAgents.ALL.indexOfFirst { it.id == walk.toId }
            if (fromIndex < 0 || toIndex < 0) return@forEach
            val startPos = if (walk.fromMeeting) meetingSeatPos(fromIndex) else deskPos(fromIndex)
            val endPos = if (walk.toMeeting) meetingSeatPos(fromIndex) else deskPos(toIndex)
            val fromRow = AGENT_ROW[fromIndex]
            val toRow = AGENT_ROW[toIndex]
            val laneY = when {
                walk.toMeeting -> if (fromRow >= 2) 244f else 180f
                walk.fromMeeting -> if (toRow >= 2) 244f else 180f
                fromRow == toRow -> floatArrayOf(88f, 172f, 250f, 332f)[fromRow]
                toRow > fromRow -> floatArrayOf(88f, 172f, 332f, 332f)[fromRow]
                else -> floatArrayOf(88f, 88f, 250f, 332f)[fromRow]
            }
            val startDoor = doorPoint(fromIndex, towardAbove = laneY < SEAT_TOP[fromIndex])
            val endDoor = doorPoint(toIndex, towardAbove = laneY < SEAT_TOP[toIndex])
            val sameRoom = !walk.toMeeting && !walk.fromMeeting && AGENT_ROOM[fromIndex] == AGENT_ROOM[toIndex]
            val pts = if (sameRoom) {
                listOf(startPos, endPos)
            } else {
                buildList {
                    add(startPos)
                    if (!walk.fromMeeting) add(startDoor)
                    add(Offset(if (walk.fromMeeting) startPos.x else startDoor.x, laneY))
                    add(Offset(if (walk.toMeeting) endPos.x else endDoor.x, laneY))
                    if (!walk.toMeeting) add(endDoor)
                    add(endPos)
                }
            }
            val segs = pts.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }
            val total = segs.sum().coerceAtLeast(0.01f)
            var remaining = total * progress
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
                if (i == segs.lastIndex) pos = pts.last()
            }
            val bob = sin(phaseNow * 12.566f) * 1.2f
            val agent = KayaAgents.ALL[fromIndex]
            drawPixelCharacter(
                cx = pos.x, topY = pos.y - 24f + bob, u = 1.85f,
                agentId = agent.id, index = fromIndex,
                shirt = Color(agent.colorHex),
                pose = KayaCharPose.WALK,
                status = KayaRobotStatus.WORKING,
                frameA = frameA,
                phase = phaseNow,
                r = ::r, circ = ::circ,
            )
            if (!walk.fromMeeting) {
                r(pos.x + 7f, pos.y - 4f + bob, 9f, 6f, Color(0xFFF7F3E8))
                r(pos.x + 7f, pos.y - 4f + bob, 9f, 1.6f, Color(0xFFD8C9A8))
            }
        }
    }
}

private enum class KayaCharPose { TYPE, READ, IDLE, WALK }

private fun poseFor(agentId: String, status: KayaRobotStatus): KayaCharPose = when (status) {
    KayaRobotStatus.WORKING -> when (agentId) {
        KayaAgents.RESEARCH.id, KayaAgents.VISION.id, KayaAgents.MEMORY.id, KayaAgents.TRAINER.id -> KayaCharPose.READ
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

    if (walking) {
        px(-4f + stride * 0.6f, 16f, 3f, 6f, pants)
        px(1f - stride * 0.6f, 16f, 3f, 6f, pants)
        px(-4f + stride * 0.6f, 22f, 3.6f, 1.4f, dark)
        px(1f - stride * 0.6f, 22f, 3.6f, 1.4f, dark)
    }

    px(-5.5f, 9f, 11f, 8f, shirt)
    px(-5.5f, 9f, 11f, 1.4f, Color.White.copy(alpha = 0.18f))

    when (pose) {
        KayaCharPose.TYPE -> {
            px(-7f, 9f, 2.4f, 4f, shirt)
            px(4.6f, 9f, 2.4f, 4f, shirt)
            val lh = if (frameA) 19f else 20f
            val rh = if (frameA) 20f else 19f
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

    px(-1.4f, 8f, 2.8f, 1.6f, skin)
    px(-5f, 0.5f, 10f, 8f, skin)
    px(-5.7f, 4.2f, 0.9f, 2.2f, skin)
    px(4.8f, 4.2f, 0.9f, 2.2f, skin)
    when (index % 4) {
        0 -> {
            px(-5.3f, -0.2f, 10.6f, 2.4f, hair)
            px(-5.3f, 2.2f, 1.4f, 2.6f, hair)
            px(3.9f, 2.2f, 1.4f, 2.6f, hair)
        }
        1 -> {
            px(-5.3f, 0.4f, 10.6f, 2f, hair)
            px(-5.3f, 2.4f, 1.4f, 2.6f, hair)
            px(3.9f, 2.4f, 1.4f, 2.6f, hair)
            pcirc(3.9f, -0.2f, 1.9f, hair)
        }
        2 -> {
            px(-5.3f, 0.8f, 10.6f, 1.8f, hair)
            px(-4f, 0f, 1.4f, 1.2f, hair)
            px(-1f, -0.4f, 1.4f, 1.6f, hair)
            px(2f, 0f, 1.4f, 1.2f, hair)
        }
        else -> {
            px(-5.3f, 0.2f, 10.6f, 2.2f, hair)
            px(-5.6f, 2.4f, 1.8f, 7f, hair)
            px(3.8f, 2.4f, 1.8f, 7f, hair)
        }
    }
    val blink = status == KayaRobotStatus.IDLE && (phase * 3f) % 1f < 0.07f
    if (blink) {
        px(-3f, 4.6f, 1.8f, 0.5f, dark)
        px(1.2f, 4.6f, 1.8f, 0.5f, dark)
    } else {
        px(-3.1f, 4f, 1.3f, 1.9f, dark)
        px(1.8f, 4f, 1.3f, 1.9f, dark)
        px(-2.8f, 4.3f, 0.5f, 0.5f, Color.White)
        px(2.1f, 4.3f, 0.5f, 0.5f, Color.White)
    }
    if (agentId == KayaAgents.RESEARCH.id || agentId == KayaAgents.MEMORY.id) {
        px(-3.4f, 3.8f, 2.3f, 0.5f, dark)
        px(1.1f, 3.8f, 2.3f, 0.5f, dark)
        px(-3.4f, 5.8f, 2.3f, 0.5f, dark)
        px(1.1f, 5.8f, 2.3f, 0.5f, dark)
    }
    if (agentId == KayaAgents.VOICE.id) {
        px(-5.2f, 0.8f, 10.4f, 1f, dark)
        px(-5.4f, 3.4f, 1.6f, 2.6f, dark)
        px(3.8f, 3.4f, 1.6f, 2.6f, dark)
        px(3.2f, 6.4f, 1.4f, 1f, dark)
    }
    px(-4.2f, 5.6f, 1.4f, 0.9f, Color(0xFFFF9DB0).copy(alpha = 0.55f))
    px(2.8f, 5.6f, 1.4f, 0.9f, Color(0xFFFF9DB0).copy(alpha = 0.55f))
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
