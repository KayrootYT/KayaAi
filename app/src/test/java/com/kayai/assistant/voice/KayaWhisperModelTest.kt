package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaWhisperModelTest {
    @Test
    fun modelSpecUsesExpectedWhisperTinyInt8FilesAndSizes() {
        val files = KayaWhisperModelSpec.files
        assertEquals(3, files.size)
        assertEquals(
            listOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt"),
            files.map { it.name }
        )
        assertEquals(12_937_772L, files[0].sizeBytes)
        assertEquals(89_855_401L, files[1].sizeBytes)
        assertEquals(816_730L, files[2].sizeBytes)
        assertEquals(103_609_903L, KayaWhisperModelSpec.totalBytes)
        files.forEach { file ->
            assertTrue(file.url.startsWith("https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/"))
            assertTrue(file.url.endsWith("/" + file.name))
        }
        assertEquals("hi", KayaWhisperModelSpec.LANGUAGE)
    }

    @Test
    fun filesStatusDistinguishesMissingIncompleteAndReady() {
        val sizes = KayaWhisperModelSpec.files.associate { it.name to it.sizeBytes as Long? }
        assertEquals(KayaWhisperModelSpec.FilesStatus.MISSING, KayaWhisperModelSpec.filesStatus(emptyMap()))
        assertEquals(
            KayaWhisperModelSpec.FilesStatus.MISSING,
            KayaWhisperModelSpec.filesStatus(KayaWhisperModelSpec.files.associate { it.name to null })
        )
        assertEquals(
            KayaWhisperModelSpec.FilesStatus.INCOMPLETE,
            KayaWhisperModelSpec.filesStatus(sizes + ("tiny-tokens.txt" to 10L))
        )
        assertEquals(
            KayaWhisperModelSpec.FilesStatus.INCOMPLETE,
            KayaWhisperModelSpec.filesStatus(sizes - "tiny-decoder.int8.onnx")
        )
        assertEquals(KayaWhisperModelSpec.FilesStatus.READY, KayaWhisperModelSpec.filesStatus(sizes))
    }

    @Test
    fun freeSpaceCheckKeepsSafetyMargin() {
        assertTrue(KayaWhisperModelSpec.hasFreeSpace(KayaWhisperModelSpec.totalBytes + KayaWhisperModelSpec.FREE_SPACE_MARGIN_BYTES))
        assertFalse(KayaWhisperModelSpec.hasFreeSpace(KayaWhisperModelSpec.totalBytes + KayaWhisperModelSpec.FREE_SPACE_MARGIN_BYTES - 1L))
        assertFalse(KayaWhisperModelSpec.hasFreeSpace(KayaWhisperModelSpec.totalBytes))
    }

    @Test
    fun autoLoadSkippedAfterCrashedLoadOrWithoutApply() {
        assertTrue(KayaWhisperModelSpec.shouldAutoLoad(applied = true, loadInterrupted = false, filesReady = true))
        assertFalse(KayaWhisperModelSpec.shouldAutoLoad(applied = true, loadInterrupted = true, filesReady = true))
        assertFalse(KayaWhisperModelSpec.shouldAutoLoad(applied = false, loadInterrupted = false, filesReady = true))
        assertFalse(KayaWhisperModelSpec.shouldAutoLoad(applied = true, loadInterrupted = false, filesReady = false))
    }

    @Test
    fun whisperBackendIsPreservedAndDefaultCloudIsUnchanged() {
        assertEquals(KayaSttBackend.WHISPER, KayaSttBackend.normalizeBackend(KayaSttBackend.WHISPER))
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.normalizeBackend(null))
        assertEquals(KayaSttBackend.OWN, KayaSttBackend.normalizeBackend(KayaSttBackend.OWN))
        assertEquals(KayaSttBackend.KAYA_API, KayaSttBackend.normalizeBackend(KayaSttBackend.KAYA_API))
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.migratedDefault(KayaSttBackend.WHISPER, alreadyMigrated = false))
        assertEquals(KayaSttBackend.WHISPER, KayaSttBackend.migratedDefault(KayaSttBackend.WHISPER, alreadyMigrated = true))
    }
}
