package com.kayai.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaTerminalTest {
    @Test
    fun taskStartedFormatsAsShellCommand() {
        val line = kayaTerminalLineFor(
            KayaAgentEvent.TaskStarted("aaj ki khabar batao"),
            "12:00:01",
        )
        assertEquals("cmd", line.kind)
        assertEquals("12:00:01", line.time)
        assertTrue(line.text.startsWith("$ kaya-agent run:"))
        assertTrue("khabar" in line.text)
    }

    @Test
    fun stepDoneFlattensNewlinesAndShowsDuration() {
        val step = KayaAgentStep("device", "Phone check", KayaAgents.DEVICE, "battery")
        val line = kayaTerminalLineFor(
            KayaAgentEvent.StepDone(step, "Battery 80%\nStorage free 10 GB", 1_234L),
            "12:00:02",
        )
        assertEquals("ok", line.kind)
        assertTrue(line.text.contains("[OK]"))
        assertTrue(line.text.contains("1234ms"))
        assertFalse(line.text.contains("\n"))
        assertTrue(line.text.contains("Battery 80% | Storage free 10 GB"))
    }

    @Test
    fun handoffShowsArrowBetweenAgents() {
        val line = kayaTerminalLineFor(
            KayaAgentEvent.Handoff(KayaAgents.PLANNER, KayaAgents.RESEARCH, "task mila"),
            "12:00:03",
        )
        assertEquals("handoff", line.kind)
        assertTrue(line.text.contains("Anaya (Planner) => Rohan (Research)"))
    }

    @Test
    fun structuredHandoffShowsStepTraceAndVerification() {
        val event = KayaAgentEvent.Handoff(
            from = KayaAgents.PLANNER,
            to = KayaAgents.RESEARCH,
            what = "approved research context",
            sourceStepId = "plan",
            targetStepId = "research",
            payloadLength = 428,
            verified = true,
        )
        val line = kayaTerminalLineFor(event, "12:00:03")
        assertTrue(line.text.contains("plan -> research"))
        assertTrue(line.text.contains("428 chars"))
        assertTrue(line.text.contains("verified"))
    }

    @Test
    fun meetingAndFreeLinesAreClassified() {
        val meeting = kayaTerminalLineFor(
            KayaAgentEvent.MeetingStarted(listOf(KayaAgents.MANAGER, KayaAgents.TRAINER)),
            "12:00:04",
        )
        assertEquals("meeting", meeting.kind)
        assertTrue("Aarav (Manager)" in meeting.text)
        val free = kayaTerminalLineFor(
            KayaAgentEvent.FreeLog("Device Bot office mein ghuma"),
            "12:00:05",
        )
        assertEquals("free", free.kind)
        assertTrue(free.text.startsWith("* "))
    }

    @Test
    fun failureIsMarkedErr() {
        val step = KayaAgentStep("vision", "Photo dekhna", KayaAgents.VISION, "dekho")
        val line = kayaTerminalLineFor(
            KayaAgentEvent.StepFailed(step, "frame nahi mila"),
            "12:00:06",
        )
        assertEquals("err", line.kind)
        assertTrue(line.text.contains("[ERR]"))
    }
}
