package com.bcova.namplayer.audio

/** One jam-track groove (index 0 is the plain metronome). */
data class Groove(val index: Int, val group: String, val name: String, val bpm: Int, val progression: Int)

/** A chord progression (index 0 = "match the groove"). */
data class Progression(val index: Int, val name: String, val bars: Int)

/**
 * The jam-track menus. The native engine owns the patterns; this is just the list of names
 * it sends over (see `jamCatalog` in native-lib.cpp), so the two can never disagree.
 */
data class JamCatalog(val grooves: List<Groove>, val progressions: List<Progression>, val keys: List<String>) {
    /** Style groups in menu order, e.g. "Metronome", "Rock & Metal"… */
    val groups: List<String> get() = grooves.map { it.group }.distinct()

    fun groovesIn(group: String): List<Groove> = grooves.filter { it.group == group }

    fun groove(index: Int): Groove = grooves.getOrElse(index) { grooves.first() }

    /** The progression that will actually play (resolves "match the groove"). */
    fun effectiveProgression(progression: Int, groove: Int): Progression =
        progressions.getOrElse(if (progression > 0) progression else groove(groove).progression) { progressions.first() }

    companion object {
        val EMPTY = JamCatalog(listOf(Groove(0, "Metronome", "Click", 100, 1)), listOf(Progression(0, "Match the groove", 1)), listOf("C"))

        fun parse(text: String): JamCatalog {
            val grooves = mutableListOf<Groove>()
            val progressions = mutableListOf<Progression>()
            val keys = mutableListOf<String>()
            for (line in text.lineSequence()) {
                val parts = line.split('|')
                when (parts.firstOrNull()) {
                    "G" -> if (parts.size >= 5) {
                        grooves += Groove(grooves.size, parts[1], parts[2], parts[3].toIntOrNull() ?: 100, parts[4].toIntOrNull() ?: 1)
                    }
                    "P" -> if (parts.size >= 3) progressions += Progression(progressions.size, parts[1], parts[2].toIntOrNull() ?: 1)
                    "K" -> if (parts.size >= 2) keys += parts[1]
                }
            }
            if (grooves.isEmpty() || progressions.isEmpty() || keys.isEmpty()) return EMPTY
            return JamCatalog(grooves, progressions, keys)
        }
    }
}
