package com.kayai.assistant.voice

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KayAiPcmWavReaderTest {
    @Test
    fun readsPcmAfterOptionalOddSizedChunk() {
        val file = createWav(sampleRate = 16_000, includeJunkChunk = true)
        try {
            val samples = KayAiPcmWavReader.read(file)
            assertEquals(3, samples.size)
            assertEquals(0.0f, samples[0], 0.0001f)
            assertEquals(0.5f, samples[1], 0.0001f)
            assertEquals(-0.5f, samples[2], 0.0001f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsUnsupportedSampleRate() {
        val file = createWav(sampleRate = 44_100, includeJunkChunk = false)
        try {
            assertThrows(IllegalArgumentException::class.java) {
                KayAiPcmWavReader.read(file)
            }
        } finally {
            file.delete()
        }
    }


    @Test
    fun rejectsRiffContainerWhoseDeclaredSizeExceedsFile() {
        val file = createWav(sampleRate = 16_000, includeJunkChunk = false)
        try {
            java.io.RandomAccessFile(file, "rw").use { raf ->
                raf.seek(4)
                val declared = file.length().toInt() + 100
                writeLeInt(raf, declared - 8)
            }
            assertThrows(IllegalArgumentException::class.java) {
                KayAiPcmWavReader.read(file)
            }
        } finally {
            file.delete()
        }
    }

    private fun createWav(sampleRate: Int, includeJunkChunk: Boolean): File {
        val body = ByteArrayOutputStream()
        val out = DataOutputStream(body)
        out.writeBytes("WAVE")
        out.writeBytes("fmt ")
        writeLeInt(out, 16)
        writeLeShort(out, 1)
        writeLeShort(out, 1)
        writeLeInt(out, sampleRate)
        writeLeInt(out, sampleRate * 2)
        writeLeShort(out, 2)
        writeLeShort(out, 16)
        if (includeJunkChunk) {
            out.writeBytes("JUNK")
            writeLeInt(out, 3)
            out.write(byteArrayOf(1, 2, 3, 0))
        }
        out.writeBytes("data")
        writeLeInt(out, 6)
        writeLeShort(out, 0)
        writeLeShort(out, 16_384)
        writeLeShort(out, -16_384)
        out.flush()

        val payload = body.toByteArray()
        val file = File.createTempFile("kaya-stt-", ".wav")
        DataOutputStream(file.outputStream()).use { wav ->
            wav.writeBytes("RIFF")
            writeLeInt(wav, payload.size)
            wav.write(payload)
        }
        return file
    }

    private fun writeLeInt(out: java.io.RandomAccessFile, value: Int) {
        out.write(value and 0xff)
        out.write((value ushr 8) and 0xff)
        out.write((value ushr 16) and 0xff)
        out.write((value ushr 24) and 0xff)
    }

    private fun writeLeInt(out: DataOutputStream, value: Int) {
        out.write(value and 0xff)
        out.write((value ushr 8) and 0xff)
        out.write((value ushr 16) and 0xff)
        out.write((value ushr 24) and 0xff)
    }

    private fun writeLeShort(out: DataOutputStream, value: Int) {
        out.write(value and 0xff)
        out.write((value ushr 8) and 0xff)
    }
}
