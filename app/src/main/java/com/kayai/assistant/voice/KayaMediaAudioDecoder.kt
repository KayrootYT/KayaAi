package com.kayai.assistant.voice

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes user-selected audio or video files (MP4, MKV, M4A, MP3, OGG, WAV, etc.)
 * into 16 kHz mono PCM16 WAV on-device using Android MediaExtractor + MediaCodec.
 */
object KayaMediaAudioDecoder {
    const val TARGET_RATE = 16_000

    fun decodeUriToWav(context: Context, uri: Uri, destWav: File): Boolean {
        val tempIn = File(context.cacheDir, "kaya-decode-${System.currentTimeMillis()}.tmp")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempIn.outputStream().buffered().use { input.copyTo(it) }
            } ?: return false
            decodeFileToWav(tempIn, destWav)
        } finally {
            tempIn.delete()
        }
    }

    fun decodeFileToWav(source: File, destWav: File): Boolean {
        if (!source.isFile || source.length() < 44L) return false
        // Fast path if already uncompressed PCM16 WAV
        if (runCatching { KayaLogMelFrontend.readMono16kWav(source) }.getOrNull()?.let { samples ->
                writeMono16kWav(destWav, samples)
                true
            } == true
        ) return true

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(source.absolutePath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val tf = extractor.getTrackFormat(i)
                val mime = tf.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = tf
                    break
                }
            }
            if (audioTrack < 0 || format == null) return false
            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val pcmOut = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxSamplesBytes = 60L * TARGET_RATE * 2L * 10L // cap ~10 min raw buffer (trainer chunks the rest)

            while (!outputDone && pcmOut.size() < maxSamplesBytes) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            outBuf.get(chunk)
                            pcmOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            val raw = pcmOut.toByteArray()
            if (raw.size < 320) return false
            val bb = java.nio.ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val totalFrames = raw.size / (2 * max(1, channelCount))
            val mono = FloatArray(totalFrames)
            for (i in 0 until totalFrames) {
                var sum = 0f
                for (c in 0 until channelCount) sum += bb.short.toFloat() / 32768f
                mono[i] = sum / max(1, channelCount)
            }
            val resampled = if (sampleRate == TARGET_RATE) mono else resample(mono, sampleRate, TARGET_RATE)
            writeMono16kWav(destWav, resampled)
            destWav.isFile && destWav.length() > 44L
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resample(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        val outLen = max(1, (input.size.toLong() * dstRate / srcRate).toInt())
        val scale = srcRate.toFloat() / dstRate
        return FloatArray(outLen) { i ->
            val pos = i * scale
            val l = min(pos.toInt(), input.lastIndex)
            val r = min(l + 1, input.lastIndex)
            val frac = pos - l
            input[l] * (1f - frac) + input[r] * frac
        }
    }

    fun writeMono16kWav(file: File, samples: FloatArray) {
        val dataBytes = samples.size * 2
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            raf.writeBytes("RIFF")
            writeLeInt(raf, 36 + dataBytes)
            raf.writeBytes("WAVEfmt ")
            writeLeInt(raf, 16)
            writeLeShort(raf, 1)
            writeLeShort(raf, 1)
            writeLeInt(raf, TARGET_RATE)
            writeLeInt(raf, TARGET_RATE * 2)
            writeLeShort(raf, 2)
            writeLeShort(raf, 16)
            raf.writeBytes("data")
            writeLeInt(raf, dataBytes)
            val buf = ByteArray(dataBytes)
            var idx = 0
            for (s in samples) {
                val v = (s.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
                buf[idx++] = (v and 0xff).toByte()
                buf[idx++] = ((v ushr 8) and 0xff).toByte()
            }
            raf.write(buf)
        }
    }

    private fun writeLeInt(raf: RandomAccessFile, value: Int) {
        raf.write(value and 0xff)
        raf.write((value ushr 8) and 0xff)
        raf.write((value ushr 16) and 0xff)
        raf.write((value ushr 24) and 0xff)
    }

    private fun writeLeShort(raf: RandomAccessFile, value: Int) {
        raf.write(value and 0xff)
        raf.write((value ushr 8) and 0xff)
    }
}
