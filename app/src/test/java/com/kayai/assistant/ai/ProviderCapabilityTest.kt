package com.kayai.assistant.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCapabilityTest {
    @Test
    fun visionFallbackOnlyIncludesVisionCapableProviders() {
        val fallbacks = AiProvider.compatibleFallbacks(AiProvider.GEMINI, needVision = true)
        assertTrue(fallbacks.isNotEmpty())
        assertTrue(fallbacks.none { it == AiProvider.GEMINI })
        assertTrue(fallbacks.none { !it.supportsVision })
    }

    @Test
    fun textFallbackExcludesFailedProviderAndRespectsMetadata() {
        val fallbacks = AiProvider.compatibleFallbacks(AiProvider.OPENAI)
        assertFalse(AiProvider.OPENAI in fallbacks)
        assertTrue(AiProvider.GEMINI in fallbacks)
        assertTrue(AiProvider.GEMINI.supportsStreaming)
    }
}
