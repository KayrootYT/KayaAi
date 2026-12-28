package com.kayai.assistant.agent

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** One streamed line in the live terminal dashboard. */
internal data class KayaTerminalLine(
    val time: String,
    val kind: String,
    val text: String,
)

/** Formats one orchestrator event as a terminal line (pure, unit-tested). */
internal fun kayaTerminalLineFor(event: KayaAgentEvent, time: String): KayaTerminalLine = when (event) {
    is KayaAgentEvent.TaskStarted -> KayaTerminalLine(
        time, "cmd", "$ kaya-agent run: ${event.task.take(90)}",
    )
    is KayaAgentEvent.StepStarted -> KayaTerminalLine(
        time, "info", "> ${event.step.agent.name} shuru: ${event.step.title}",
    )
    is KayaAgentEvent.Handoff -> KayaTerminalLine(
        time, "handoff",
        "-> ${event.from.name} => ${event.to.name} [${event.sourceStepId ?: "free"} -> ${event.targetStepId ?: "free"}; ${event.payloadLength} chars; ${if (event.verified) "verified" else "unverified"}]: ${event.what.replace("\n", " | ").take(110)}",
    )
    is KayaAgentEvent.StepDone -> KayaTerminalLine(
        time, "ok",
        "[OK] ${event.step.agent.name} done (${event.durationMs}ms): ${event.result.replace("\n", " | ").take(150)}",
    )
    is KayaAgentEvent.StepFailed -> KayaTerminalLine(
        time, "err", "[ERR] ${event.step.agent.name} fail: ${event.error.take(150)}",
    )
    is KayaAgentEvent.MeetingStarted -> KayaTerminalLine(
        time, "meeting",
        "MEETING-ROOM: ${event.attendees.joinToString(", ") { it.name }} baith gaye - review shuru",
    )
    is KayaAgentEvent.MeetingEnded -> KayaTerminalLine(
        time, "meeting",
        "MEETING minutes ready (${event.minutes.lines().size} lines - memory mein save)",
    )
    is KayaAgentEvent.FreeLog -> KayaTerminalLine(time, "free", "* ${event.text.take(190)}")
    is KayaAgentEvent.TaskDone -> KayaTerminalLine(
        time, "done", "[DONE] saara kaam ho gaya - poora summary neeche timeline mein",
    )
}

private fun terminalKindColor(kind: String): Color = when (kind) {
    "cmd" -> Color(0xFF9BEAFF)
    "info" -> Color(0xFFFFD166)
    "ok" -> Color(0xFF4BE3A4)
    "err" -> Color(0xFFFF8FA3)
    "handoff" -> Color(0xFFFF8FB1)
    "meeting" -> Color(0xFFC59BFF)
    "free" -> Color(0xFF7CEBFF)
    "done" -> Color(0xFF4BE3A4)
    else -> Color(0xFF8FE3B0)
}

private val SPINNER_FRAMES = listOf("|", "/", "-", "\\")

/**
 * Terminal-emulator style live dashboard for running tasks: a dark window with
 * traffic-light dots, timestamped streaming log lines (one per orchestrator
 * event), an ASCII spinner + status bar while agents work, auto-scroll to the
 * newest line, a clear button, and a `$` input line where typing a task and
 * pressing Enter launches exactly the same task flow as the Agents button.
 */
@Composable
internal fun KayaTerminalDashboard(
    lines: List<KayaTerminalLine>,
    live: Boolean,
    freeMode: Boolean,
    activeSummary: String,
    onClear: () -> Unit,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    bodyHeight: Dp = 198.dp,
) {
    val transition = rememberInfiniteTransition(label = "terminal-spin")
    val phase by transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Restart),
        label = "spin-phase",
    )
    val phaseNow = phase
    val spinner = SPINNER_FRAMES[(phaseNow * SPINNER_FRAMES.size).toInt() % SPINNER_FRAMES.size]
    val cursorOn = (phaseNow * 2f) % 1f < 0.55f
    var cmd by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            delay(70L)
            runCatching { scroll.animateScrollTo(scroll.maxValue) }
        }
    }

    val borderColor = Color(0xFF1E3A2A)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF060B08),
        modifier = modifier.border(1.dp, borderColor, RoundedCornerShape(14.dp)),
    ) {
        Column {
            // title bar
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF0D1512))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(11.dp).clip(CircleShape).background(Color(0xFFFF5F57)))
                Box(Modifier.size(11.dp).clip(CircleShape).background(Color(0xFFFFBD2E)))
                Box(Modifier.size(11.dp).clip(CircleShape).background(Color(0xFF28CA42)))
                Text(
                    "agent-room - live terminal",
                    Modifier.weight(1f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    color = Color(0xFF7FE3B0),
                )
                if (live) {
                    Text(
                        "$spinner LIVE",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFFD166),
                    )
                } else {
                    Text(
                        "idle",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = Color(0xFF5A6B8C),
                    )
                }
                TextButton(onClick = onClear) {
                    Text("clear", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF6FE7FF))
                }
            }
            HorizontalDivider(color = borderColor)

            // streaming lines
            Box(Modifier.fillMaxWidth().height(bodyHeight)) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (lines.isEmpty()) {
                        Text(
                            "terminal khaali hai - task chalao ya free mode on karo, yahan sab live dikhega.",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFF3E6B52),
                        )
                    }
                    lines.forEach { line ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                line.time,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = Color(0xFF3E7A5A),
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                line.text,
                                Modifier.weight(1f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = terminalKindColor(line.kind),
                            )
                        }
                    }
                    if (live) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                spinner,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFD166),
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                activeSummary,
                                Modifier.weight(1f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = Color(0xFFFFD166),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = borderColor)

            // status bar
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF0D1512))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        freeMode -> "FREE MODE"
                        live -> "RUNNING"
                        else -> "READY"
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4BE3A4),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    activeSummary.take(64),
                    Modifier.weight(1f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Color(0xFF7E967F),
                    maxLines = 1,
                )
                Text(
                    if (cursorOn) "_" else " ",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4BE3A4),
                )
            }
            HorizontalDivider(color = borderColor)

            // terminal input: type a task, Enter launches it
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "$",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4BE3A4),
                )
                OutlinedTextField(
                    value = cmd,
                    onValueChange = { cmd = it.take(300) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = !live,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = Color(0xFFD8FFE9),
                    ),
                    placeholder = {
                        Text(
                            "task likho, Enter dabao - jaise: aaj ki khabar batao",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFF3E6B52),
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF4BE3A4),
                        unfocusedBorderColor = borderColor,
                        disabledBorderColor = borderColor,
                        focusedContainerColor = Color(0xFF08110C),
                        unfocusedContainerColor = Color(0xFF08110C),
                        disabledContainerColor = Color(0xFF08110C),
                        focusedTextColor = Color(0xFFD8FFE9),
                        unfocusedTextColor = Color(0xFFD8FFE9),
                        disabledTextColor = Color(0xFF5A7A66),
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val submitted = cmd.trim()
                            if (submitted.isNotBlank()) {
                                onSubmit(submitted)
                                cmd = ""
                            }
                        },
                    ),
                )
            }
        }
    }
}
