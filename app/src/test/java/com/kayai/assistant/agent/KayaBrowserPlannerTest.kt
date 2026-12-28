package com.kayai.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaBrowserPlannerTest {
    @Test fun websiteRequestAddsBrowserWorker() {
        val plan = KayaAgentOrchestrator.plan("open website example.com")
        val browserSteps = plan.steps.filter { it.agent.id == KayaAgents.BROWSER.id }
        assertEquals(1, browserSteps.size)
        assertTrue(plan.layers().flatten().any { it.id == "browser" })
    }

    @Test fun browserSearchRequestAddsBrowserWorker() {
        val plan = KayaAgentOrchestrator.plan("browser search cats")
        assertTrue(plan.steps.any { it.agent.id == KayaAgents.BROWSER.id })
    }

    @Test fun ordinaryResearchRequestDoesNotOpenBrowserWorkspace() {
        val plan = KayaAgentOrchestrator.plan("latest weather in Delhi")
        assertTrue(plan.steps.none { it.agent.id == KayaAgents.BROWSER.id })
        assertTrue(plan.steps.any { it.agent.id == KayaAgents.RESEARCH.id })
    }
}
