package com.kayai.assistant.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaSherpaAsrMoonshineConfigTest {
    @Test
    fun splitMoonshinePackUsesFourGraphMoonshineConfig() {
        val dir = createTempDir(prefix = "kayastt-moonshine-")
        try {
            listOf(
                "preprocess.onnx",
                "encode.onnx",
                "uncached_decode.onnx",
                "cached_decode.onnx",
                "tokens.txt",
            ).forEach { File(dir, it).writeText("fixture") }

            val configs = KayaSherpaAsr.candidateConfigs(dir)

            assertEquals(1, configs.size)
            val moonshine = configs.single().moonshine
            assertEquals(File(dir, "preprocess.onnx").absolutePath, moonshine.preprocessor)
            assertEquals(File(dir, "encode.onnx").absolutePath, moonshine.encoder)
            assertEquals(File(dir, "uncached_decode.onnx").absolutePath, moonshine.uncachedDecoder)
            assertEquals(File(dir, "cached_decode.onnx").absolutePath, moonshine.cachedDecoder)
            assertEquals(File(dir, "tokens.txt").absolutePath, configs.single().tokens)
            assertEquals(2, configs.single().numThreads)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incompleteMoonshinePackDoesNotGetMisclassifiedAsGenericCtc() {
        val dir = createTempDir(prefix = "kayastt-incomplete-")
        try {
            listOf("preprocess.onnx", "encode.onnx", "tokens.txt").forEach {
                File(dir, it).writeText("fixture")
            }
            assertTrue(KayaSherpaAsr.candidateConfigs(dir).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
