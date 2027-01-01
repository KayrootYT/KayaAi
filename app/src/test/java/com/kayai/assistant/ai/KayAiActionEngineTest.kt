package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiActionEngineTest {
    @Test
    fun parsesAndStripsActionDirectives() {
        val result = KayAiActionEngine.parse(
            "WhatsApp khol rahi hoon! [[KAYA_ACTION:OPEN_APP:WhatsApp]]"
        )
        assertEquals("WhatsApp khol rahi hoon!", result.text)
        assertEquals(1, result.actions.size)
        assertEquals("OPEN_APP", result.actions.first().type)
        assertEquals("WhatsApp", result.actions.first().payload)
    }

    @Test
    fun supportsMultipleActionsInSingleReply() {
        val result = KayAiActionEngine.parse(
            "Yaad rakh liya aur alarm laga rahi hoon. [[KAYA_ACTION:REMEMBER:User name is Aman]] [[KAYA_ACTION:SET_ALARM:07:30:Wake up]]"
        )
        assertEquals("Yaad rakh liya aur alarm laga rahi hoon.", result.text)
        assertEquals(2, result.actions.size)
        assertEquals("REMEMBER", result.actions[0].type)
        assertEquals("SET_ALARM", result.actions[1].type)
    }

    @Test
    fun stripsMalformedDirectivesWithoutCrashing() {
        val result = KayAiActionEngine.parse("Done [[KAYA_ACTION:BROKEN_TAG]]")
        assertEquals("Done", result.text)
        assertTrue(result.actions.isEmpty())
    }

    @Test
    fun parsesGenericAppTextAction() {
        val result = KayAiActionEngine.parse("Text fill kar dunga. [[KAYA_ACTION:TYPE_TEXT:Nice video]] [[KAYA_ACTION:PRESS_ENTER:submit]]")
        assertEquals(2, result.actions.size)
        assertEquals("TYPE_TEXT", result.actions[0].type)
        assertEquals("Nice video", result.actions[0].payload)
        assertEquals("PRESS_ENTER", result.actions[1].type)
    }

    @Test
    fun parsesLiveScreenCaptureAction() {
        val result = KayAiActionEngine.parse(
            "Screen dekh raha hoon. [[KAYA_ACTION:CAPTURE_AND_ANALYZE:Find the Search button]]"
        )
        assertEquals(1, result.actions.size)
        assertEquals("CAPTURE_AND_ANALYZE", result.actions[0].type)
        assertEquals("Find the Search button", result.actions[0].payload)
    }

    @Test
    fun parsesWaitAndVerificationActions() {
        val result = KayAiActionEngine.parse(
            "Thoda wait. [[KAYA_ACTION:WAIT:1500]] [[KAYA_ACTION:VERIFY_TEXT:Search results]]"
        )
        assertEquals(2, result.actions.size)
        assertEquals("WAIT", result.actions[0].type)
        assertEquals("1500", result.actions[0].payload)
        assertEquals("VERIFY_TEXT", result.actions[1].type)
    }

    @Test
    fun parsesBrowserWorkflowActions() {
        val result = KayAiActionEngine.parse(
            "Browser khol raha hoon. [[KAYA_ACTION:OPEN_URL:https://www.google.com]] [[KAYA_ACTION:BROWSER_SEARCH:Delhi Mumbai flight]]"
        )
        assertEquals(2, result.actions.size)
        assertEquals("OPEN_URL", result.actions[0].type)
        assertEquals("https://www.google.com", result.actions[0].payload)
        assertEquals("BROWSER_SEARCH", result.actions[1].type)
    }

    @Test
    fun finalSafetyNormalizesCoordinatesAndStopsSensitiveScreens() {
        assertEquals(540 to 1200, KayaFinalSafety.normalizeCoordinate("540,1200", 1080, 2400))
        assertEquals(540 to 1200, KayaFinalSafety.normalizeCoordinate("0.5,0.5", 1080, 2400))
        assertTrue(KayaFinalSafety.mustStop("Please complete CAPTCHA"))
        assertTrue(KayaFinalSafety.mustStop("Payment checkout"))
        assertTrue(!KayaFinalSafety.mustStop("Search results for Delhi hotels"))
    }

    @Test
    fun resultCardsBlockCheckoutAndRequireHttps() {
        assertTrue(KayaResultStore.isSafePublicResult("https://example.com/product/123"))
        assertTrue(!KayaResultStore.isSafePublicResult("http://example.com/product/123"))
        assertTrue(!KayaResultStore.isSafePublicResult("https://example.com/checkout/payment"))
    }

    @Test
    fun shoppingAndTripTemplatesClassifyAndFindMissingFacts() {
        assertEquals(KayaTaskTemplates.Kind.SHOPPING, KayaTaskTemplates.kind("find a red shoe under 3000 rupees"))
        assertEquals(KayaTaskTemplates.Kind.TRIP, KayaTaskTemplates.kind("plan Goa trip for 5 days"))
        assertTrue(KayaTaskTemplates.missingTrip("goa trip").contains("origin") || KayaTaskTemplates.missingTrip("goa trip").contains("dates"))
        assertTrue(KayaTaskTemplates.instructions("goa trip plan karo").contains("Missing details"))
        assertTrue(KayaTaskTemplates.instructions("find a red shoe under 3000 rupees").contains("Shopping Workflow"))
    }

    @Test
    fun screenActionTypesAreSharedBetweenMissionLoopAndAuthorization() {
        assertTrue(KayAiActionEngine.isScreenActionType("TAP_ID"))
        assertTrue(KayAiActionEngine.isScreenActionType("WAIT_FOR_TEXT"))
        assertTrue(KayAiActionEngine.isScreenActionType("RUN_MACRO"))
        assertTrue(KayAiActionEngine.isScreenActionType("OPEN_APP"))
        assertFalse(KayAiActionEngine.isScreenActionType("SEND_WHATSAPP"))
        assertFalse(KayAiActionEngine.isScreenActionType("REMEMBER"))
    }

    @Test
    fun voiceInterruptCommandsStopTheLoop() {
        assertTrue(KayaAgentLoop.isInterruptCommand("ruko screen task"))
        assertTrue(KayaAgentLoop.isInterruptCommand("stop this task"))
        assertTrue(!KayaAgentLoop.isInterruptCommand("continue shopping search"))
    }

    @Test
    fun agentLoopHasHardCycleAndTimeBounds() {
        val start = 1_000L
        assertTrue(KayaAgentLoop.shouldContinue(1, start, start + 1_000L, false))
        assertTrue(!KayaAgentLoop.shouldContinue(KayaAgentLoop.MAX_CYCLES, start, start + 1_000L, false))
        assertTrue(!KayaAgentLoop.shouldContinue(1, start, start + KayaAgentLoop.MAX_TASK_MS + 1L, false))
        assertTrue(!KayaAgentLoop.shouldContinue(1, start, start + 1_000L, true))
    }

    @Test
    fun taskRecoveryStopsAtThreeAttempts() {
        assertTrue(KayaTaskRecovery.shouldRetry(1, true))
        assertTrue(KayaTaskRecovery.shouldRetry(2, true))
        assertTrue(!KayaTaskRecovery.shouldRetry(3, true))
        assertEquals("SCROLL_DOWN", KayaTaskRecovery.recoveryAction(1))
        assertEquals("STOP_AND_REPORT", KayaTaskRecovery.recoveryAction(3))
    }

    @Test
    fun sensitivePackagesStayBlocked() {
        assertTrue(com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitivePackage("com.example.wallet"))
        assertTrue(com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitivePackage("com.phonepe.app"))
        assertTrue(!com.kayai.assistant.device.KayaScreenAgentPolicy.isSensitivePackage("com.google.android.chrome"))
    }

    @Test
    fun paymentAndSecretTasksRequireConfirmation() {
        assertEquals(KayaTaskSafety.Risk.CONFIRMATION_REQUIRED, KayaTaskSafety.classify("place order and pay now"))
        assertEquals(KayaTaskSafety.Risk.CONFIRMATION_REQUIRED, KayaTaskSafety.classify("enter OTP"))
        assertTrue(KayaTaskSafety.isSensitiveFieldLabel("Card CVV"))
    }

    @Test
    fun parsesWaitForTextSpecWithModeAndBoundedTimeout() {
        val appear = KayAiActionEngine.parseWaitForText("Your video is ready|appear|300")
        assertEquals("Your video is ready", appear?.text)
        assertEquals(true, appear?.waitForAppear)
        assertEquals(300_000L, appear?.timeoutMs)

        val disappear = KayAiActionEngine.parseWaitForText("Creating image|disappear|300")
        assertEquals(false, disappear?.waitForAppear)
        assertEquals(300_000L, disappear?.timeoutMs)

        assertEquals(true, KayAiActionEngine.parseWaitForText("Loading")?.waitForAppear)
        assertEquals(30_000L, KayAiActionEngine.parseWaitForText("Loading")?.timeoutMs)
        assertEquals(600_000L, KayAiActionEngine.parseWaitForText("Done|appear|9999")?.timeoutMs)
        assertEquals(1_000L, KayAiActionEngine.parseWaitForText("Done|appear|0")?.timeoutMs)
        assertEquals(null, KayAiActionEngine.parseWaitForText("  |appear|30"))
        assertEquals(null, KayAiActionEngine.parseWaitForText("Done|sideways|30"))
    }

    @Test
    fun parsesWaitForTextDirectiveFromReply() {
        val result = KayAiActionEngine.parse(
            "Video ban raha hai. [[KAYA_ACTION:WAIT_FOR_TEXT:Your video is ready|appear|300]]"
        )
        assertEquals("Video ban raha hai.", result.text)
        assertEquals(1, result.actions.size)
        assertEquals("WAIT_FOR_TEXT", result.actions.first().type)
        assertEquals("Your video is ready|appear|300", result.actions.first().payload)
    }

    @Test
    fun finalStepGuardRecognizesCommitLabelsAndExplicitConfirmation() {
        assertTrue(KayaTaskSafety.isFinalCommitLabel("Place Order"))
        assertTrue(KayaTaskSafety.isFinalCommitLabel("Pay Now ₹249"))
        assertTrue(KayaTaskSafety.isFinalCommitLabel("Proceed to Pay"))
        assertFalse(KayaTaskSafety.isFinalCommitLabel("Add to cart"))
        assertFalse(KayaTaskSafety.isFinalCommitLabel("Search"))

        assertTrue(KayaTaskSafety.hasExplicitFinalCommit("haan pay kar do"))
        assertTrue(KayaTaskSafety.hasExplicitFinalCommit("place order karo"))
        assertFalse(KayaTaskSafety.hasExplicitFinalCommit("milk order karo"))
        assertFalse(KayaTaskSafety.hasExplicitFinalCommit("don't place order"))
        assertFalse(KayaTaskSafety.hasExplicitFinalCommit("pay mat karo"))
        assertFalse(KayaTaskSafety.hasExplicitFinalCommit("do not pay now"))

        assertTrue(KayaTaskSafety.isExplicitConfirmation("haan"))
        assertTrue(KayaTaskSafety.isExplicitConfirmation("Yes, kar do"))
        assertTrue(KayaTaskSafety.isExplicitConfirmation("bilkul"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("nahi"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("haan mat karo"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("ok"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("theek hai"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("please"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("ji"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("aage badho"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation("chalo"))
        assertFalse(KayaTaskSafety.isExplicitConfirmation(""))
    }

    @Test
    fun taskStateKeepsConfirmationStopAfterLaterStepUpdate() {
        KayaScreenTaskState.clear()
        KayaScreenTaskState.start("Place order", 2)
        KayaScreenTaskState.requireConfirmation("Final step blocked")
        KayaScreenTaskState.update(2, 2, "next step")
        assertEquals("Confirmation required", KayaScreenTaskState.snapshot().status)
        assertTrue(KayaScreenTaskState.snapshot().needsConfirmation)
        KayaScreenTaskState.clear()
    }

    @Test
    fun taskStateTracksStepAndStop() {
        KayaScreenTaskState.clear()
        KayaScreenTaskState.start("Open shopping site", 3)
        KayaScreenTaskState.update(2, 3, "Search product")
        val snapshot = KayaScreenTaskState.snapshot()
        assertEquals(2, snapshot.stepIndex)
        assertEquals(3, snapshot.stepCount)
        assertEquals("Search product", snapshot.step)
        KayaScreenTaskState.cancel()
        assertTrue(KayaScreenTaskState.cancelled)
        assertEquals("Stopped", KayaScreenTaskState.snapshot().status)
        KayaScreenTaskState.clear()
    }

    @Test
    fun parsesScreenAgentTargetingActions() {
        val result = KayAiActionEngine.parse(
            "Screen handle ho rahi hai. [[KAYA_ACTION:CLICK_DESCRIPTION:Search]] [[KAYA_ACTION:TYPE_TEXT:Delhi to Mumbai flight]] [[KAYA_ACTION:CLICK_POINT:540,1200]]"
        )
        assertEquals(3, result.actions.size)
        assertEquals("CLICK_DESCRIPTION", result.actions[0].type)
        assertEquals("Search", result.actions[0].payload)
        assertEquals("TYPE_TEXT", result.actions[1].type)
        assertEquals("Delhi to Mumbai flight", result.actions[1].payload)
        assertEquals("CLICK_POINT", result.actions[2].type)
        assertEquals("540,1200", result.actions[2].payload)
    }

    @Test
    fun dashboardCanPauseResumeAndStopTask() {
        KayaScreenTaskState.clear()
        KayaScreenTaskState.start("Open a public website", 2)
        KayaScreenTaskState.pause()
        assertEquals("Paused", KayaScreenTaskState.snapshot().status)
        assertTrue(KayaScreenTaskState.snapshot().paused)

        KayaScreenTaskState.resume()
        assertEquals("Running", KayaScreenTaskState.snapshot().status)
        assertFalse(KayaScreenTaskState.snapshot().paused)

        KayaScreenTaskState.cancel()
        assertEquals("Stopped", KayaScreenTaskState.snapshot().status)
        assertTrue(KayaScreenTaskState.cancelled)
    }

    @Test
    fun parsesComputerUseUiAndGestureActions() {
        val result = KayAiActionEngine.parse(
            "Screen inspect karo. [[KAYA_ACTION:FIND_UI:visible controls]] [[KAYA_ACTION:LONG_PRESS:540,1200]] [[KAYA_ACTION:SWIPE:540,1500,540,500,350]]"
        )
        assertEquals(3, result.actions.size)
        assertEquals("FIND_UI", result.actions[0].type)
        assertEquals("LONG_PRESS", result.actions[1].type)
        assertEquals("540,1200", result.actions[1].payload)
        assertEquals("SWIPE", result.actions[2].type)
        assertEquals("540,1500,540,500,350", result.actions[2].payload)
    }

    @Test
    fun parsesTodoAndForgetActionsAndUpdatesPlanInstructions() {
        val result = KayAiActionEngine.parse(
            "Pehle YouTube kholti hoon. [[KAYA_ACTION:TODO:completed:Open YouTube | in_progress:Search song | pending:Play and verify]] [[KAYA_ACTION:FORGET:old address]]"
        )
        assertEquals(2, result.actions.size)
        assertEquals("TODO", result.actions[0].type)
        assertEquals("FORGET", result.actions[1].type)
        val instructions = KayAiActionEngine.instructions()
        assertTrue(instructions.contains("TODO"))
        assertTrue(instructions.contains("FORGET"))
    }

    @Test
    fun todoParserNormalizesStatusesAndEnforcesOneActiveStep() {
        val fresh = KayaTaskTodoState.parse("Open YouTube | Search song | Play song")
        assertEquals(3, fresh.size)
        assertEquals(KayaTaskTodoState.IN_PROGRESS, fresh[0].status)
        assertEquals(KayaTaskTodoState.PENDING, fresh[1].status)
        assertEquals(KayaTaskTodoState.PENDING, fresh[2].status)

        val explicit = KayaTaskTodoState.parse(
            "[x] Open YouTube | [~] Search song | [>] Play song | [ ] Verify playback"
        )
        assertEquals(KayaTaskTodoState.COMPLETED, explicit[0].status)
        assertEquals(KayaTaskTodoState.IN_PROGRESS, explicit[1].status)
        assertEquals(1, explicit.count { it.status == KayaTaskTodoState.IN_PROGRESS })
        assertEquals(KayaTaskTodoState.PENDING, explicit[2].status)
        assertEquals(KayaTaskTodoState.PENDING, explicit[3].status)

        val noneActive = KayaTaskTodoState.parse("completed:Open YouTube | pending:Search song")
        assertEquals(1, noneActive.count { it.status == KayaTaskTodoState.IN_PROGRESS })
        assertEquals("Search song", noneActive.first { it.status == KayaTaskTodoState.IN_PROGRESS }.content)

        val allDone = KayaTaskTodoState.parse("done:One | completed:Two")
        assertTrue(allDone.all { it.status == KayaTaskTodoState.COMPLETED })
        assertTrue(allDone.none { it.status == KayaTaskTodoState.IN_PROGRESS })

        val withActiveForm = KayaTaskTodoState.parse("in_progress:Open app => Opening app")
        assertEquals("Open app", withActiveForm.first().content)
        assertEquals("Opening app", withActiveForm.first().activeForm)
    }

    @Test
    fun parsesMayaStyleNumberedElementActions() {
        val read = KayAiActionEngine.parse("Pehle screen padhti hoon. [[KAYA_ACTION:READ_SCREEN:current]]")
        assertEquals("Pehle screen padhti hoon.", read.text)
        assertEquals("READ_SCREEN", read.actions.single().type)
        assertEquals("current", read.actions.single().payload)

        val tap = KayAiActionEngine.parse("Ab button dabati hoon. [[KAYA_ACTION:TAP_ID:3]]")
        assertEquals("TAP_ID", tap.actions.single().type)
        assertEquals("3", tap.actions.single().payload)
    }

    @Test
    fun recognizesHindiAndHinglishStopPhrasesWithoutSubstringFalsePositives() {
        listOf("ruko zara", "ruk jao", "band kar do", "कृपया रुक जाओ", "बंद करो", "cancel kar do")
            .forEach { assertTrue("Expected stop phrase: $it", KayaAgentLoop.isInterruptCommand(it)) }
        assertFalse(KayaAgentLoop.isInterruptCommand("nonstop music chalao"))
        assertFalse(KayaAgentLoop.isInterruptCommand("continue shopping search"))
    }
}
