package com.bcova.namplayer.trainer

/**
 * Trainer exercises: original drills written out as tab. No songs — every line here is a
 * scale, a pattern or a riff made up for this app.
 *
 * Strings are numbered like tab, top line first: 0 = high e … 5 = low E (standard tuning).
 */
object Guitar {
    /** MIDI note of each open string, high e first. */
    val OPEN = intArrayOf(64, 59, 55, 50, 45, 40)
    val STRING_NAMES = arrayOf("high e", "B", "G", "D", "A", "low E")
    private val NAMES = arrayOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

    fun midi(string: Int, fret: Int): Int = OPEN[string] + fret

    fun noteName(midi: Int): String = NAMES[midi.mod(12)]

    fun hzOf(midi: Int): Double = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
}

/** One note to play: when (in beats from the start of the exercise), where, and for how long. */
data class TabNote(val beat: Double, val string: Int, val fret: Int, val beats: Double = 0.5) {
    val midi: Int get() = Guitar.midi(string, fret)
}

enum class TrainerPath(val label: String, val blurb: String) {
    WARMUPS("Warm-ups", "Get both hands moving and in time"),
    SCALES("Scales", "The shapes every solo is built from"),
    RIFFS("Riffs", "Original riffs over a full band"),
}

/**
 * @param groove, key, progression the jam-track backing (see JamCatalog): groove 0 = click only.
 * @param bars the exercise's length; it loops seamlessly in loop mode.
 */
data class Exercise(
    val id: String,
    val title: String,
    val subtitle: String,
    val path: TrainerPath,
    val level: Int,
    val bpm: Int,
    val bars: Int,
    val notes: List<TabNote>,
    val groove: Int = 0,
    val key: Int = 9,
    val progression: Int = 1,
    val beatsPerBar: Int = 4,
    val tip: String = "",
) {
    val lengthBeats: Double get() = (bars * beatsPerBar).toDouble()

    /** Bars [from, to) on their own, starting at beat 0 (for "loop the tricky bit"). */
    fun slice(from: Int, to: Int): Exercise {
        val start = from * beatsPerBar.toDouble()
        val end = to * beatsPerBar.toDouble()
        val part = notes.filter { it.beat >= start - 1e-9 && it.beat < end - 1e-9 }.map { it.copy(beat = it.beat - start) }
        val label = if (to - from == 1) "bar ${from + 1}" else "bars ${from + 1}–$to"
        // A one-chord backing, so the part's chords don't fight the band's progression.
        return copy(id = "$id@$from-$to", subtitle = "$title, $label", bars = to - from, notes = part, progression = if (progression == 0) 0 else oneChord())
    }

    private fun oneChord(): Int = if (progression in MINOR_PROGRESSIONS) 2 else 1

    companion object {
        private val MINOR_PROGRESSIONS = setOf(2, 4, 8, 9)
    }
}

/** Jam catalog indices the exercises use (see Jam.cpp). */
private object Jam {
    const val CLICK = 0
    const val STRAIGHT_ROCK = 1
    const val DRIVING_ROCK = 2
    const val SLOW_BLUES = 8
    const val TEXAS_SHUFFLE = 9
    const val POP_ROCK = 13
    const val BALLAD = 14
    const val TWO_STEP = 17

    const val ONE_MAJOR = 1
    const val ONE_MINOR = 2
    const val TWELVE_BAR = 3
    const val MINOR_BLUES = 4
    const val POP = 5
    const val MINOR_ROCK = 8

    const val KEY_C = 0
    const val KEY_E = 4
    const val KEY_G = 7
    const val KEY_A = 9
}

/** A tab position, written like a tab player says it: string (0 = high e) and fret. */
private typealias Pos = Pair<Int, Int>

private fun p(string: Int, fret: Int): Pos = string to fret

/** Lay [positions] out one after another, [step] beats apart, starting at [start]. */
private fun run(positions: List<Pos>, step: Double, start: Double = 0.0, beats: Double = step): List<TabNote> =
    positions.mapIndexed { i, (s, f) -> TabNote(start + i * step, s, f, beats) }

/** Swung eighths: the second eighth of each beat lands two-thirds of the way through it. */
private fun swung(positions: List<Pos>, start: Double = 0.0): List<TabNote> =
    positions.mapIndexed { i, (s, f) -> TabNote(start + i / 2 + if (i % 2 == 1) 2.0 / 3.0 else 0.0, s, f, if (i % 2 == 0) 2.0 / 3.0 else 1.0 / 3.0) }

/** Up a shape, then back down without repeating the top note. */
private fun upAndDown(up: List<Pos>): List<Pos> = up + up.dropLast(1).reversed()

object Exercises {

    /** Four fingers, one per fret, across all six strings and back. */
    private fun spider(): Exercise {
        val up = (5 downTo 0).flatMap { s -> (1..4).map { f -> p(s, f + 4) } } // frets 5-8, low E to high e
        val down = (0..5).flatMap { s -> (4 downTo 1).map { f -> p(s, f + 4) } }
        val notes = run(up + down, 0.5)
        return Exercise(
            "spider", "Chromatic spider", "One finger per fret, frets 5–8", TrainerPath.WARMUPS, 1, 70, 6, notes,
            groove = Jam.CLICK, tip = "Keep each finger over its own fret. Slow and even beats fast and messy.",
        )
    }

    private fun openStrings(): Exercise {
        val notes = run((5 downTo 0).map { p(it, 0) } + (1..5).map { p(it, 0) }, 1.0)
        return Exercise(
            "open", "Open strings", "Pick each string once, in time", TrainerPath.WARMUPS, 1, 60, 3, notes,
            groove = Jam.CLICK, tip = "Pick from the wrist. Let each string ring until the next one.",
        )
    }

    private fun oneString(): Exercise {
        val frets = listOf(0, 2, 3, 5, 7, 8, 7, 5, 3, 2, 0)
        val notes = run(frets.map { p(4, it) }, 1.0)
        return Exercise(
            "one-string", "Up and down one string", "A minor on the A string", TrainerPath.WARMUPS, 1, 72, 3, notes,
            groove = Jam.BALLAD, key = Jam.KEY_A, progression = Jam.ONE_MINOR,
            tip = "Slide your whole hand along the neck; watch the fret, not the string.",
        )
    }

    private fun minorPentatonic(): Exercise {
        val up = listOf(p(5, 5), p(5, 8), p(4, 5), p(4, 7), p(3, 5), p(3, 7), p(2, 5), p(2, 7), p(1, 5), p(1, 8), p(0, 5), p(0, 8))
        val notes = run(upAndDown(up), 0.5)
        return Exercise(
            "pent-minor", "Minor pentatonic", "Box 1 in A, fret 5", TrainerPath.SCALES, 1, 80, 3, notes,
            groove = Jam.STRAIGHT_ROCK, key = Jam.KEY_A, progression = Jam.ONE_MINOR,
            tip = "The shape every rock solo starts from. Index finger stays on fret 5.",
        )
    }

    private fun majorPentatonic(): Exercise {
        val up = listOf(p(5, 5), p(4, 2), p(4, 4), p(3, 2), p(3, 4), p(2, 2), p(2, 4), p(1, 2), p(1, 5), p(0, 2), p(0, 5))
        val notes = run(upAndDown(up), 0.5)
        return Exercise(
            "pent-major", "Major pentatonic", "A major, around fret 2", TrainerPath.SCALES, 1, 90, 3, notes,
            groove = Jam.TWO_STEP, key = Jam.KEY_A, progression = Jam.ONE_MAJOR,
            tip = "Same shape as F♯ minor — major and minor pentatonic are cousins.",
        )
    }

    private fun blues(): Exercise {
        val up = listOf(p(5, 5), p(5, 8), p(4, 5), p(4, 6), p(4, 7), p(3, 5), p(3, 7), p(2, 5), p(2, 7), p(2, 8), p(1, 5), p(1, 8), p(0, 5), p(0, 8))
        val line = upAndDown(up) // 27 notes
        val notes = swung(line)
        return Exercise(
            "blues-scale", "Blues scale", "A blues, swung eighths", TrainerPath.SCALES, 2, 84, 4, notes,
            groove = Jam.TEXAS_SHUFFLE, key = Jam.KEY_A, progression = Jam.TWELVE_BAR,
            tip = "Long-short, long-short: lean on the first note of each pair.",
        )
    }

    private fun naturalMinor(): Exercise {
        val up = listOf(p(5, 5), p(5, 7), p(5, 8), p(4, 5), p(4, 7), p(4, 8), p(3, 5), p(3, 7))
        val notes = run(upAndDown(up), 0.5)
        return Exercise(
            "minor-scale", "Natural minor", "A minor, three notes per string", TrainerPath.SCALES, 2, 80, 2, notes,
            groove = Jam.POP_ROCK, key = Jam.KEY_A, progression = Jam.MINOR_ROCK,
            tip = "Index, middle, pinky on each string. Stretch from the knuckles, not the wrist.",
        )
    }

    private fun major(): Exercise {
        val up = listOf(p(4, 3), p(4, 5), p(3, 2), p(3, 3), p(3, 5), p(2, 2), p(2, 4), p(2, 5))
        val notes = run(upAndDown(up), 0.5)
        return Exercise(
            "major-scale", "Major scale", "C major, open position", TrainerPath.SCALES, 2, 84, 2, notes,
            groove = Jam.POP_ROCK, key = Jam.KEY_C, progression = Jam.POP,
            tip = "Do–re–mi. Sing along if you can; it trains your ear too.",
        )
    }

    private fun arpeggios(): Exercise {
        // A minor, then G major, chord tones only: one bar of eighths each, up and back.
        val am = listOf(p(5, 5), p(5, 8), p(4, 7), p(3, 7), p(2, 5), p(3, 7), p(4, 7), p(5, 8))
        val g = listOf(p(5, 3), p(5, 7), p(4, 5), p(3, 5), p(2, 4), p(3, 5), p(4, 5), p(5, 7))
        val notes = run(am, 0.5) + run(am, 0.5, 4.0) + run(g, 0.5, 8.0) + run(g, 0.5, 12.0)
        return Exercise(
            "arpeggios", "Arpeggios", "Am and G, chord tones only", TrainerPath.SCALES, 3, 76, 4, notes,
            groove = Jam.BALLAD, key = Jam.KEY_A, progression = Jam.MINOR_ROCK,
            tip = "Let the notes ring into each other, like a picked chord.",
        )
    }

    /** A walking boogie through a 12-bar blues in A: the line moves with the band's chords. */
    private fun boogie(): Exercise {
        fun bar(root: Int, string: Int): List<Pos> {
            // root, 3rd, 5th, 6th, ♭7th, 6th, 5th, 3rd (string = the root's string, low E or A)
            val up = string - 1
            return listOf(p(string, root), p(string, root + 4), p(up, root + 2), p(up, root + 4), p(up, root + 5), p(up, root + 4), p(up, root + 2), p(string, root + 4))
        }
        val a = bar(0, 4)
        val d = bar(0, 3)
        val e = bar(0, 5)
        val form = listOf(a, a, a, a, d, d, a, a, e, d, a, e)
        val notes = form.flatMapIndexed { i, b -> swung(b, i * 4.0) }
        return Exercise(
            "boogie", "Boogie in A", "Walking line through a 12-bar blues", TrainerPath.RIFFS, 2, 100, 12, notes,
            groove = Jam.TEXAS_SHUFFLE, key = Jam.KEY_A, progression = Jam.TWELVE_BAR,
            tip = "The line follows the chords: A, then D in bar 5, E in bar 9.",
        )
    }

    private fun rockRiff(): Exercise {
        val bar1 = listOf(p(5, 0), p(5, 0), p(5, 3), p(5, 0), p(5, 5), p(5, 0), p(5, 3), p(5, 2))
        val bar2 = listOf(p(5, 0), p(5, 0), p(5, 3), p(5, 0), p(4, 0), p(4, 2), p(5, 3), p(5, 2))
        val notes = run(bar1, 0.5) + run(bar2, 0.5, 4.0)
        return Exercise(
            "rock-riff", "Low E gallop", "An original riff on the low strings", TrainerPath.RIFFS, 1, 96, 2, notes,
            groove = Jam.DRIVING_ROCK, key = Jam.KEY_E, progression = Jam.ONE_MINOR,
            tip = "Keep the picking hand moving down-up, even when you don't hit the string.",
        )
    }

    private fun slowBlues(): Exercise {
        // An answer phrase on the top strings: a tune to hum, around fret 5 in A.
        val phrase = listOf(
            TabNote(0.0, 0, 8, 1.0), TabNote(1.0, 0, 5, 1.0), TabNote(2.0, 1, 8, 1.0), TabNote(3.0, 1, 5, 1.0),
            TabNote(4.0, 2, 7, 1.5), TabNote(5.5, 2, 5, 0.5), TabNote(6.0, 3, 7, 2.0),
            TabNote(8.0, 1, 5, 1.0), TabNote(9.0, 1, 8, 1.0), TabNote(10.0, 0, 5, 2.0),
            TabNote(12.0, 1, 8, 1.0), TabNote(13.0, 1, 5, 1.0), TabNote(14.0, 2, 7, 2.0),
        )
        return Exercise(
            "slow-blues", "Slow blues phrase", "Call and answer, top strings", TrainerPath.RIFFS, 1, 66, 4, phrase,
            groove = Jam.SLOW_BLUES, key = Jam.KEY_A, progression = Jam.MINOR_BLUES,
            tip = "Fewer notes, more feel. Let the long notes sing.",
        )
    }

    private fun popMelody(): Exercise {
        val m = listOf(
            TabNote(0.0, 1, 3, 1.0), TabNote(1.0, 1, 1, 1.0), TabNote(2.0, 1, 0, 1.0), TabNote(3.0, 2, 2, 1.0),
            TabNote(4.0, 2, 0, 1.5), TabNote(5.5, 2, 2, 0.5), TabNote(6.0, 1, 0, 2.0),
            TabNote(8.0, 0, 0, 1.0), TabNote(9.0, 1, 3, 1.0), TabNote(10.0, 1, 1, 1.0), TabNote(11.0, 1, 0, 1.0),
            TabNote(12.0, 2, 0, 1.0), TabNote(13.0, 2, 2, 1.0), TabNote(14.0, 1, 0, 2.0),
        )
        return Exercise(
            "pop-melody", "Open-position melody", "A tune in G, top three strings", TrainerPath.RIFFS, 1, 88, 4, m,
            groove = Jam.POP_ROCK, key = Jam.KEY_G, progression = Jam.POP,
            tip = "Melodies need clean notes: press just behind the fret.",
        )
    }

    val ALL: List<Exercise> = listOf(
        openStrings(), spider(), oneString(),
        minorPentatonic(), majorPentatonic(), naturalMinor(), major(), blues(), arpeggios(),
        popMelody(), rockRiff(), slowBlues(), boogie(),
    )

    fun byId(id: String): Exercise? {
        val base = id.substringBefore('@')
        val ex = ALL.firstOrNull { it.id == base } ?: return null
        val range = id.substringAfter('@', "").split('-').mapNotNull { it.toIntOrNull() }
        return if (range.size == 2) ex.slice(range[0], range[1]) else ex
    }

    fun inPath(path: TrainerPath): List<Exercise> = ALL.filter { it.path == path }
}
