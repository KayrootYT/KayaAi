package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderTest {
    @Test
    fun providerIdsAreUniqueAndStable() {
        val ids = AiProvider.values().map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.containsAll(listOf(
            "gemini", "openai", "openrouter", "deepseek", "groq",
            "together", "mistral", "xai", "nvidia", "deepinfra"
        )))
    }

    @Test
    fun unknownProviderFallsBackToGeminiInsteadOfAnInvalidEndpoint() {
        assertEquals(AiProvider.GEMINI, AiProvider.fromId("not-a-provider"))
        assertEquals(AiProvider.OPENAI, AiProvider.fromId("OPENAI"))
    }

    @Test
    fun freeTierProvidersHaveWorkingDefaultsAndKeyPages() {
        listOf(AiProvider.GEMINI, AiProvider.NVIDIA, AiProvider.GROQ, AiProvider.OPENROUTER).forEach { provider ->
            assertTrue(provider.freeTierNote?.isNotBlank() == true)
            assertTrue(provider.keyUrl.startsWith("https://"))
            assertTrue(provider.defaultModel.isNotBlank())
        }
        assertEquals("openrouter/free", AiProvider.OPENROUTER.defaultModel)
        assertEquals("openai/gpt-oss-120b", AiProvider.GROQ.defaultModel)
        assertEquals("nvidia/nemotron-3.5-lightning-30b-a3b", AiProvider.NVIDIA.defaultModel)
    }

    @Test
    fun nvidiaRequiresHostedApiCatalogKeyFormat() {
        val error = runCatching { ProviderApiClient(AiProvider.NVIDIA, "not-an-nvidia-key") }.exceptionOrNull()
        assertTrue(error?.message?.contains("nvapi-") == true)
        val valid = runCatching { ProviderApiClient(AiProvider.NVIDIA, "nvapi-test-placeholder") }
        assertTrue(valid.isSuccess)
    }

    @Test
    fun everyOpenAiCompatibleProviderUsesHttpsAndHasDefaultModel() {
        AiProvider.values().filter { it != AiProvider.GEMINI }.forEach { provider ->
            assertTrue(provider.baseUrl.startsWith("https://"))
            assertTrue(provider.defaultModel.isNotBlank())
            assertNotEquals("", provider.title)
        }
    }
}
