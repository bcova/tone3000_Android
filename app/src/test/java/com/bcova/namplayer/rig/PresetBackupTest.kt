package com.bcova.namplayer.rig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PresetBackupTest {
    private fun tempDir() = Files.createTempDirectory("backup").toFile()

    @Test
    fun roundTripToAnotherPhone() {
        val phoneA = RigStore(tempDir())
        val amp = java.io.File(tempDir(), "amp.nam").apply { writeText("{\"amp\":1}") }
        val cab = java.io.File(tempDir(), "cab.wav").apply { writeBytes(ByteArray(100) { it.toByte() }) }
        val ampName = phoneA.importToLibrary(amp, "Plexi.nam").name
        val cabName = phoneA.importToLibrary(cab, "4x12.wav").name
        val presets = listOf(
            Preset("1", "Crunch", RigState(blocks = listOf(SavedBlock("AMP", file = ampName), SavedBlock("CAB", file = cabName)))),
            Preset("2", "Clean", RigState(blocks = listOf(SavedBlock("AMP", file = ampName)), bass = 7f)),
        )
        val zip = ByteArrayOutputStream()
        assertEquals(2, PresetBackup.export(presets, phoneA, zip))

        // Phone B already has a different file called Plexi.nam and a preset called "Clean".
        val phoneB = RigStore(tempDir())
        val other = java.io.File(tempDir(), "x.nam").apply { writeText("something else entirely") }
        phoneB.importToLibrary(other, "Plexi.nam")
        val result = PresetBackup.import(ByteArrayInputStream(zip.toByteArray()), phoneB, setOf("Clean"), tempDir())
        assertEquals(2, result.presets.size)
        assertEquals(0, result.missingFiles)
        assertEquals(listOf("Crunch", "Clean (imported)"), result.presets.map { it.name })
        assertTrue(result.presets.none { it.id == "1" || it.id == "2" })
        val importedAmp = result.presets[0].rig.blocks[0].file!!
        assertNotEquals("Plexi.nam", importedAmp) // didn't overwrite phone B's own file
        assertEquals("{\"amp\":1}", phoneB.libraryFile(importedAmp).readText())
        assertEquals(100L, phoneB.libraryFile(result.presets[0].rig.blocks[1].file!!).length())
        assertEquals(7f, result.presets[1].rig.bass)
    }

    @Test
    fun ignoresPathTricksInsideTheZip() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            z.putNextEntry(ZipEntry("tones/../../evil.nam")); z.write("x".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("presets.json")); z.write("""{"presets":[]}""".toByteArray()); z.closeEntry()
        }
        val store = RigStore(tempDir())
        PresetBackup.import(ByteArrayInputStream(bytes.toByteArray()), store, emptySet(), tempDir())
        assertTrue(store.libraryFile("evil.nam").exists()) // landed inside the library, by bare name
    }
}
