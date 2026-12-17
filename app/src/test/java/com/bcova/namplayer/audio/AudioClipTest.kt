package com.bcova.namplayer.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioClipTest {
    private fun stereoPcm(seconds: Int, left: Short, right: Short): File {
        val f = File.createTempFile("clip", ".pcm")
        val frames = seconds * AudioClip.RATE
        val b = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { b.putShort(left); b.putShort(right) }
        f.writeBytes(b.array())
        return f
    }

    @Test
    fun writesMono24BitWav() {
        val pcm = stereoPcm(10, 1000, 3000)
        val out = File.createTempFile("clip", ".wav")
        val secs = AudioClip.writeClip(pcm, 2.0, 5.0, out)
        assertEquals(5.0, secs, 1e-9)
        val bytes = out.readBytes()
        assertEquals(44 + 5 * 48_000 * 3, bytes.size)
        val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals(1, h.getShort(22).toInt()) // mono
        assertEquals(48_000, h.getInt(24))
        assertEquals(24, h.getShort(34).toInt())
        // First sample: (1000 + 3000) / 2 = 2000, shifted to 24-bit.
        val s = (bytes[44].toInt() and 0xFF) or ((bytes[45].toInt() and 0xFF) shl 8) or (bytes[46].toInt() shl 16)
        assertEquals(2000 shl 8, s)
    }

    @Test
    fun clampsLengthAndRefusesTinyClips() {
        val pcm = stereoPcm(40, 0, 0)
        val out = File.createTempFile("clip", ".wav")
        assertEquals(30.0, AudioClip.writeClip(pcm, 0.0, 60.0, out), 1e-9) // 30 s max
        assertEquals(2.5, AudioClip.writeClip(pcm, 37.5, 10.0, out), 1e-9) // what's left
        assertThrows(IllegalArgumentException::class.java) { AudioClip.writeClip(pcm, 39.0, 10.0, out) }
    }
}
