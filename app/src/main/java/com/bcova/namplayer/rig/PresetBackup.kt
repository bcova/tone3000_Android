package com.bcova.namplayer.rig

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One ZIP with every preset and the tone files they use, to move them to another phone or keep
 * a backup. Like packing the whole gig bag into one case: presets.json says how things are wired,
 * and tones/ holds the .nam and .wav files.
 */
object PresetBackup {
    private const val MANIFEST = "presets.json"
    private const val TONES = "tones/"
    private const val MAX_FILE_BYTES = 200L * 1024 * 1024 // a single tone file; NAM files are far smaller

    @Serializable
    data class Manifest(val app: String = "Ampfield", val format: Int = 1, val presets: List<Preset>)

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    data class ImportResult(val presets: List<Preset>, val files: Int, val missingFiles: Int)

    /** Writes [presets] and their tone files. Returns how many tone files were included. */
    fun export(presets: List<Preset>, store: RigStore, out: OutputStream): Int {
        var files = 0
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(json.encodeToString(Manifest(presets = presets)).toByteArray())
            zip.closeEntry()
            for (name in presets.flatMap { it.rig.files }.toSortedSet()) {
                val f = store.libraryFile(name)
                if (!f.isFile) continue
                zip.putNextEntry(ZipEntry(TONES + name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                files++
            }
        }
        return files
    }

    /**
     * Reads a backup: tone files go into the library, presets come back with new ids (so they
     * never replace yours) and " (imported)" added when the name is already taken.
     */
    fun import(input: InputStream, store: RigStore, existingNames: Set<String>, scratch: File): ImportResult {
        scratch.mkdirs()
        var manifest: Manifest? = null
        val renamed = HashMap<String, String>() // name in the backup -> name in this phone's library
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                when {
                    entry.isDirectory -> Unit
                    entry.name == MANIFEST -> manifest = runCatching {
                        json.decodeFromString<Manifest>(zip.readBytes().decodeToString())
                    }.getOrElse { throw IOException("This backup's preset list is damaged.") }
                    entry.name.startsWith(TONES) -> {
                        // Only the bare file name: never trust paths inside a zip ("../../x").
                        val name = entry.name.removePrefix(TONES).substringAfterLast('/').substringAfterLast('\\')
                        val lower = name.lowercase()
                        if (name.isBlank() || !(lower.endsWith(".nam") || lower.endsWith(".wav"))) continue
                        val tmp = File(scratch, "import.part")
                        tmp.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_FILE_BYTES) throw IOException("A file in this backup is too big to be a tone.")
                                o.write(buf, 0, n)
                            }
                        }
                        renamed[name] = store.importToLibrary(tmp, name).name
                        tmp.delete()
                    }
                }
            }
        }
        val m = manifest ?: throw IOException("That isn't an Ampfield preset backup.")
        val taken = existingNames.toMutableSet()
        var missing = 0
        val presets = m.presets.map { p ->
            val blocks = p.rig.blocks.map { b ->
                val file = b.file ?: return@map b
                val stored = renamed[file]
                if (stored == null) missing++
                b.copy(file = stored ?: file)
            }
            var name = p.name
            if (name in taken) name = "${p.name} (imported)"
            var n = 2
            while (name in taken) name = "${p.name} (imported $n)".also { n++ }
            taken += name
            Preset(UUID.randomUUID().toString(), name, p.rig.copy(blocks = blocks))
        }
        return ImportResult(presets, renamed.size, missing)
    }
}
