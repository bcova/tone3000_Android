package com.bcova.namplayer.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Cuts a clip for TONE3000's Search by Audio: mono, 48 kHz, 24-bit WAV, 2 to 30 seconds.
 * (TONE3000 accepts up to 60 s; their own search box uses up to 30.)
 */
object AudioClip {
    const val RATE = 48_000
    const val MIN_SECONDS = 2.0
    const val MAX_SECONDS = 30.0

    /**
     * Reads [seconds] of a 48 kHz stereo 16-bit PCM file (see TrackLibrary) from [startSeconds],
     * mixes it to mono and writes a 24-bit WAV to [out]. Returns the clip length in seconds.
     */
    fun writeClip(pcmStereo16: File, startSeconds: Double, seconds: Double, out: File): Double {
        val totalFrames = pcmStereo16.length() / 4
        val start = (startSeconds * RATE).toLong().coerceIn(0, totalFrames)
        val frames = (seconds.coerceAtMost(MAX_SECONDS) * RATE).toLong().coerceAtMost(totalFrames - start).toInt()
        require(frames >= MIN_SECONDS * RATE) { "Pick at least ${MIN_SECONDS.toInt()} seconds of audio." }
        val pcm = ByteArray(frames * 4)
        RandomAccessFile(pcmStereo16, "r").use { f ->
            f.seek(start * 4)
            f.readFully(pcm)
        }
        val inBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val data = ByteArray(frames * 3)
        for (i in 0 until frames) {
            val mono = (inBuf.getShort().toInt() + inBuf.getShort().toInt()) / 2 // 16-bit range
            val v = mono shl 8 // to 24-bit
            data[i * 3] = (v and 0xFF).toByte()
            data[i * 3 + 1] = ((v shr 8) and 0xFF).toByte()
            data[i * 3 + 2] = ((v shr 16) and 0xFF).toByte()
        }
        out.parentFile?.mkdirs()
        out.outputStream().use { o ->
            o.write(wavHeader(dataBytes = data.size, channels = 1, bitsPerSample = 24, rate = RATE))
            o.write(data)
        }
        return frames.toDouble() / RATE
    }

    fun wavHeader(dataBytes: Int, channels: Int, bitsPerSample: Int, rate: Int): ByteArray {
        val blockAlign = channels * bitsPerSample / 8
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(rate); putInt(rate * blockAlign); putShort(blockAlign.toShort()); putShort(bitsPerSample.toShort())
            put("data".toByteArray()); putInt(dataBytes)
        }.array()
    }
}
