package com.kayai.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaTaskPlanPolicyTest {
    private fun step(id: String, dependencies: List<String> = emptyList()) =
        KayaAgentStep(id, id, KayaAgents.PLANNER, "task", dependencies)

    @Test
    fun independentStepsShareExecutionLayer() {
        val plan = KayaTaskPlan("research and device check", listOf(
            step("start"), step("research", listOf("start")), step("device", listOf("start")),
            step("report", listOf("research", "device")),
        ))
        val result = KayaTaskPlanPolicy.validate(plan)
        assertTrue(result.valid)
        assertEquals(listOf(listOf("start"), listOf("research", "device"), listOf("report")),
            result.layers.map { layer -> layer.map { it.id } })
    }

    @Test
    fun rejectsMissingAndSelfDependencies() {
        val missing = KayaTaskPlan("task", listOf(step("a", listOf("absent"))))
        val self = KayaTaskPlan("task", listOf(step("a", listOf("a"))))
        assertFalse(KayaTaskPlanPolicy.validate(missing).valid)
        assertFalse(KayaTaskPlanPolicy.validate(self).valid)
    }

    @Test
    fun rejectsCyclesAndDuplicateIds() {
        val cycle = KayaTaskPlan("task", listOf(step("a", listOf("b")), step("b", listOf("a"))))
        val duplicate = KayaTaskPlan("task", listOf(step("a"), step("a")))
        assertTrue(KayaTaskPlanPolicy.validate(cycle).errors.any { it.contains("cycle") })
        assertTrue(KayaTaskPlanPolicy.validate(duplicate).errors.any { it.contains("unique") })
    }

    @Test
    fun rejectsOversizedOrBlankTasksAndPlans() {
        assertFalse(KayaTaskPlanPolicy.validate(KayaTaskPlan(" ", listOf(step("a")))).valid)
        assertFalse(KayaTaskPlanPolicy.validate(KayaTaskPlan("x".repeat(2_001), listOf(step("a")))).valid)
        val tooMany = KayaTaskPlan("task", (0..KayaTaskPlanPolicy.MAX_STEPS).map { step("s$it") })
        assertFalse(KayaTaskPlanPolicy.validate(tooMany).valid)
    }

    @Test
    fun replanningRemovesCompletedStepsAndTheirDependencies() {
        val original = KayaTaskPlan("task", listOf(
            step("prepare"), step("research", listOf("prepare")),
            step("compare", listOf("research")), step("report", listOf("compare")),
        ))
        val next = KayaTaskPlanPolicy.replan(original, setOf("prepare", "research"))
        assertEquals(listOf("compare", "report"), next.steps.map { it.id })
        assertEquals(emptyList<String>(), next.steps.first().dependsOn)
        assertEquals(listOf("compare"), next.steps.last().dependsOn)
        assertTrue(KayaTaskPlanPolicy.validate(next).valid)
    }

    @Test
    fun replanRejectsUnknownCompletedIds() {
        val plan = KayaTaskPlan("task", listOf(step("prepare")))
        assertFalse(runCatching { KayaTaskPlanPolicy.replan(plan, setOf("unknown")) }.isSuccess)
    }
}
