package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test

class KayAiSttModelTest {
    @Test
    fun catalogContainsHindiEnglishAndHinglishModels() {
        assertEquals(
            setOf("hi-hinglish-swift", "hindi-indicconformer", "english-fastconformer"),
            KayAiSttModel.values().map { it.id }.toSet(),
        )
    }

    @Test
    fun everyModelHasAnOnnxGraphAndTokens() {
        KayAiSttModel.values().forEach { model ->
            assertTrue(model.files.any { it.localName.endsWith(".onnx") })
            assertTrue(model.files.any { it.localName == "tokens.txt" })
            assertTrue(model.files.all { it.minimumBytes > 0L })
            assertTrue(model.estimatedTotalBytes > 0L)
        }
    }

    @Test
    fun catalogUsesHttpsUpstreamModelUrls() {
        KayAiSttModel.values().flatMap { model ->
            model.files.map { model.remoteUrl(it) }
        }.forEach { url ->
            assertTrue(url.startsWith("https://huggingface.co/"))
            assertTrue(url.contains(KayAiSttModel.REPOSITORY))
        }
    }

    @Test
    fun modelFamiliesMatchTheirGraphLayouts() {
        assertEquals(KayAiSttModel.Family.WHISPER, KayAiSttModel.HINGLISH_SWIFT.family)
        assertEquals(KayAiSttModel.Family.NEMO_CTC, KayAiSttModel.HINDI.family)
        assertEquals(KayAiSttModel.Family.NEMO_CTC, KayAiSttModel.ENGLISH.family)
    }
}
