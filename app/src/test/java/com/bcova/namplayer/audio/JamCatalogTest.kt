package com.bcova.namplayer.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class JamCatalogTest {
    private val text = """
        G|Metronome|Click|100|1
        G|Rock & Metal|Straight rock|110|3
        G|Rock & Metal|Thrash|190|2
        G|Blues & Shuffle|Texas shuffle|120|3
        P|Match the groove|1
        P|One chord (major)|1
        P|One chord (minor)|1
        P|12-bar blues|12
        K|C
        K|C#
    """.trimIndent()

    @Test
    fun parsesGroovesProgressionsAndKeys() {
        val c = JamCatalog.parse(text)
        assertEquals(4, c.grooves.size)
        assertEquals(listOf("Metronome", "Rock & Metal", "Blues & Shuffle"), c.groups)
        assertEquals(listOf("Straight rock", "Thrash"), c.groovesIn("Rock & Metal").map { it.name })
        assertEquals(190, c.groove(2).bpm)
        assertEquals(4, c.progressions.size)
        assertEquals(listOf("C", "C#"), c.keys)
    }

    @Test
    fun matchTheGrooveUsesTheGroovesProgression() {
        val c = JamCatalog.parse(text)
        assertEquals("12-bar blues", c.effectiveProgression(0, 1).name)
        assertEquals("One chord (minor)", c.effectiveProgression(0, 2).name)
        assertEquals("One chord (major)", c.effectiveProgression(1, 2).name)
    }

    @Test
    fun badTextFallsBackToEmpty() {
        assertSame(JamCatalog.EMPTY, JamCatalog.parse("nonsense"))
    }
}
