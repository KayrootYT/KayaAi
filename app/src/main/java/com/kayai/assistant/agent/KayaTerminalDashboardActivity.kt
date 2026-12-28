package com.kayai.assistant.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.KayaTheme
import com.kayai.assistant.normalizeThemeMode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen terminal-emulator style dashboard with live agent logs and `$` task input. */
class KayaTerminalDashboardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = normalizeThemeMode(
            getSharedPreferences("kayai_appearance", MODE_PRIVATE).getString("mode", "dark")
        )
        val initialTask = intent.getStringExtra(KayaAgentRoomActivity.EXTRA_TASK)
            ?.trim()
            ?.takeUnless { it.isNullOrBlank() }
        intent.removeExtra(KayaAgentRoomActivity.EXTRA_TASK)
        setContent {
            KayaTheme(mode = mode) {
                KayaTerminalDashboardScreen(initialTask = initialTask)
            }
        }
    }
}

@Composable
private fun KayaTerminalDashboardScreen(initialTask: String? = null) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var freeMode by remember { mutableStateOf(false) }
    val events = remember { mutableStateListOf<KayaAgentEvent>() }
    val eventChannel = remember { Channel<KayaAgentEvent>(Channel.UNLIMITED) }
    val terminalLines = remember { mutableStateListOf<KayaTerminalLine>() }

    LaunchedEffect(Unit) {
        terminalLines += KayaTerminalLine(
            kayaTerminalTimeNow(), "boot",
            "# KayaAI AgentOS terminal attached - ${KayaAgents.ALL.size} agents online",
        )
        terminalLines += KayaTerminalLine(kayaTerminalTimeNow(), "cmd", "$ agentos status --all")
        for (event in eventChannel) {
            events.add(event)
            terminalLines += kayaTerminalLineFor(event, kayaTerminalTimeNow())
        }
    }

    LaunchedEffect(freeMode) {
        if (freeMode) {
            try {
                KayaAgentOrchestrator.runFreeSession(
                    context = context.applicationContext,
                    onEvent = { event -> eventChannel.trySend(event) },
                    isActive = { freeMode },
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Screen closed or free mode turned off.
            }
        }
    }

    LaunchedEffect(initialTask) {
        val task = initialTask ?: return@LaunchedEffect
        if (!running) {
            running = true
            try {
                KayaAgentOrchestrator.execute(
                    context = context.applicationContext,
                    task = task,
                    imageJpeg = null,
                    speakAnswer = true,
                ) { event -> eventChannel.trySend(event) }
            } finally {
                running = false
            }
        }
    }

    val launchTask: (String) -> Unit = { raw ->
        val task = raw.trim()
        if (task.isNotBlank() && !running && !freeMode) {
            events.clear()
            running = true
            scope.launch {
                try {
                    KayaAgentOrchestrator.execute(
                        context = context.applicationContext,
                        task = task,
                        imageJpeg = null,
                        speakAnswer = true,
                    ) { event -> eventChannel.trySend(event) }
                } finally {
                    running = false
                }
            }
        }
    }

    val workingNames = remember(events.toList()) {
        val active = linkedMapOf<String, String>()
        for (event in events) {
            when (event) {
                is KayaAgentEvent.StepStarted -> active[event.step.agent.id] = event.step.agent.name
                is KayaAgentEvent.StepDone -> active.remove(event.step.agent.id)
                is KayaAgentEvent.StepFailed -> active.remove(event.step.agent.id)
                else -> Unit
            }
        }
        active.values.toList()
    }
    val activeSummary = when {
        workingNames.isNotEmpty() -> "kaam par: " + workingNames.joinToString(", ")
        freeMode -> "free agents ghum rahe hain"
        running -> "agents koordine kar rahe hain"
        else -> "koi agent kaam par nahi hai"
    }

    BackHandler(enabled = true) { (context as? android.app.Activity)?.finish() }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { (context as? android.app.Activity)?.finish() }) { Text("‹ Back") }
                Text("KAYA • TERMINAL", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "Kaya Terminal Dashboard",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Live agent logs — neeche `$` par task likho aur Enter dabao.",
                color = colors.onSurfaceVariant,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    if (running) return@OutlinedButton
                    val on = !freeMode
                    terminalLines += KayaTerminalLine(
                        kayaTerminalTimeNow(), "cmd",
                        if (on) "$ free-mode on -- agents free hain" else "$ free-mode off",
                    )
                    freeMode = on
                    if (!on) running = false
                }, enabled = !running) {
                    Text(if (freeMode) "Free Mode: ON" else "Free Mode: OFF")
                }
            }
            KayaTerminalDashboard(
                lines = terminalLines.toList(),
                live = running || freeMode,
                freeMode = freeMode,
                activeSummary = activeSummary,
                onClear = {
                    terminalLines.clear()
                    terminalLines += KayaTerminalLine(
                        kayaTerminalTimeNow(), "boot",
                        "# screen saaf - terminal dobara attached",
                    )
                },
                onSubmit = { submitted -> launchTask(submitted) },
                modifier = Modifier.fillMaxWidth(),
                bodyHeight = 380.dp,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun kayaTerminalTimeNow(): String =
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
