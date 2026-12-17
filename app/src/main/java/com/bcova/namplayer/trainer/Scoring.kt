package com.bcova.namplayer.trainer

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.roundToInt

/** A note the listener heard: engine frame of the pick, its pitch (0 = unclear). */
data class Heard(val frame: Long, val hz: Double, val clarity: Double, val levelDb: Double)

/** One reading of the native listener (see trainerPoll in native-lib.cpp). */
data class TrainerPoll(
    val frame: Long,
    /** Engine frame where the jam's bar 1 started; -1 until it has. */
    val bar0Frame: Long,
    val sampleRate: Double,
    val hz: Double,
    val clarity: Double,
    val levelDb: Double,
    val notes: List<Heard>,
) {
    companion object {
        fun parse(v: DoubleArray): TrainerPoll? {
            if (v.size < 7) return null
            val count = v[6].toInt()
            if (count < 0 || v.size < 7 + count * 4) return null
            val notes = (0 until count).map { k ->
                val o = 7 + k * 4
                Heard(v[o].toLong(), v[o + 1], v[o + 2], v[o + 3])
            }
            return TrainerPoll(v[0].toLong(), v[1].toLong(), v[2].takeIf { it > 0 } ?: 48000.0, v[3], v[4], v[5], notes)
        }
    }
}

/** Semitones from [hz] to [midi] (positive = sharp). */
fun semitonesFrom(hz: Double, midi: Int): Double = 12.0 * log2(hz / Guitar.hzOf(midi))

/** True if [hz] is [midi] (within half a semitone), or exactly an octave off (a common detector slip). */
fun pitchMatches(hz: Double, midi: Int, tolerance: Double = 0.5): Boolean {
    if (hz <= 0) return false
    val d = semitonesFrom(hz, midi)
    return abs(d) <= tolerance || abs(abs(d) - 12.0) <= tolerance
}

fun nearestMidi(hz: Double): Int = (69 + 12 * log2(hz / 440.0)).roundToInt()

enum class Verdict { PERFECT, EARLY, LATE, MISS }

/** How one expected note went. offsetMs: + late, - early. */
data class Judgement(val pass: Int, val index: Int, val verdict: Verdict, val offsetMs: Double = 0.0) {
    val hit: Boolean get() = verdict != Verdict.MISS
}

data class LaneSummary(
    val notes: Int,
    val hits: Int,
    val perfect: Int,
    val early: Int,
    val late: Int,
    val missed: Int,
    val wrongNotes: Int,
    val bestStreak: Int,
    /** Average timing of the notes you hit (+ late, - early). */
    val meanOffsetMs: Double,
    /** Per string (0 = high e): hit fraction, or null if the string wasn't used. */
    val byString: List<Double?>,
    /** The bar (0-based) with the lowest hit rate, if any bar was below 100%. */
    val troubleBar: Int?,
    val troubleBarAccuracy: Double,
) {
    /** Notes hit / notes played, 0..1. */
    val accuracy: Double get() = if (notes == 0) 0.0 else hits.toDouble() / notes
    val perfectRate: Double get() = if (hits == 0) 0.0 else perfect.toDouble() / hits
}

/**
 * Scores the tab lane. Like a referee with a stopwatch: every note in the tab has a moment it
 * should be picked; a pick within [windowMs] of it with the right pitch counts.
 *
 * Times are seconds from the start of bar 1 of the exercise, already corrected for latency.
 * In loop mode the exercise repeats forever; pass k starts at k × its length.
 */
class LaneScorer(
    val exercise: Exercise,
    val bpm: Double,
    val loop: Boolean,
    private val windowMs: Double = 150.0,
    private val perfectMs: Double = 40.0,
) {
    val beatSec: Double = 60.0 / bpm
    val lengthSec: Double = exercise.lengthBeats * beatSec
    private val notes = exercise.notes
    private val judged = HashMap<Long, Judgement>()
    private var judgedUntil = 0.0 // every note before this time has a verdict
    var streak = 0
        private set
    var bestStreak = 0
        private set
    var wrongNotes = 0
        private set
    /** The newest verdicts first, for the screen's "Perfect / Late" flash. */
    var lastJudgement: Judgement? = null
        private set

    private fun key(pass: Int, index: Int): Long = pass.toLong() * 100_000 + index

    fun timeOf(pass: Int, index: Int): Double = pass * lengthSec + notes[index].beat * beatSec

    fun judgement(pass: Int, index: Int): Judgement? = judged[key(pass, index)]

    /** True once the whole exercise (not looping) has gone by. */
    fun finished(nowSec: Double): Boolean = !loop && nowSec > lengthSec + windowMs / 1000.0

    /** Passes that have notes near [t] seconds. */
    private fun passesNear(t: Double): IntRange {
        if (!loop) return 0..0
        val p = floor(t / lengthSec).toInt()
        return (p - 1).coerceAtLeast(0)..(p + 1)
    }

    /** A pick heard at [t] seconds. Returns the verdict if it matched a note. */
    fun onHeard(t: Double, hz: Double): Judgement? {
        val window = windowMs / 1000.0
        var best: Pair<Int, Int>? = null
        var bestDist = Double.MAX_VALUE
        var inWindow = false
        for (pass in passesNear(t)) {
            for (i in notes.indices) {
                val at = timeOf(pass, i)
                val dist = abs(t - at)
                if (dist > window || judged.containsKey(key(pass, i))) continue
                inWindow = true
                // Unclear pitch: trust the timing. Clear pitch: it has to be the right note.
                if (hz > 0 && !pitchMatches(hz, notes[i].midi)) continue
                if (dist < bestDist) {
                    bestDist = dist
                    best = pass to i
                }
            }
        }
        val (pass, index) = best ?: run {
            if (inWindow || t >= -window) wrongNotes++
            streak = 0
            return null
        }
        val offsetMs = (t - timeOf(pass, index)) * 1000.0
        val verdict = when {
            abs(offsetMs) <= perfectMs -> Verdict.PERFECT
            offsetMs < 0 -> Verdict.EARLY
            else -> Verdict.LATE
        }
        val j = Judgement(pass, index, verdict, offsetMs)
        judged[key(pass, index)] = j
        streak++
        bestStreak = maxOf(bestStreak, streak)
        lastJudgement = j
        return j
    }

    /** Marks notes nobody played as missed once their window has passed. Returns the new misses. */
    fun advance(nowSec: Double): List<Judgement> {
        val cutoff = nowSec - windowMs / 1000.0
        if (cutoff <= judgedUntil) return emptyList()
        val misses = mutableListOf<Judgement>()
        val lastPass = if (loop) floor(cutoff / lengthSec).toInt() else 0
        val firstPass = if (loop) floor(judgedUntil / lengthSec).toInt().coerceAtLeast(0) else 0
        for (pass in firstPass..lastPass) {
            for (i in notes.indices) {
                val at = timeOf(pass, i)
                if (at < judgedUntil || at >= cutoff) continue
                if (!judged.containsKey(key(pass, i))) {
                    val j = Judgement(pass, i, Verdict.MISS)
                    judged[key(pass, i)] = j
                    misses += j
                    streak = 0
                    lastJudgement = j
                }
            }
        }
        judgedUntil = cutoff
        return misses
    }

    fun summary(): LaneSummary {
        val all = judged.values.toList()
        val hits = all.filter { it.hit }
        val byString = (0..5).map { s ->
            val onString = all.filter { notes[it.index].string == s }
            if (onString.isEmpty()) null else onString.count { it.hit }.toDouble() / onString.size
        }
        val bpb = exercise.beatsPerBar
        val byBar = all.groupBy { (notes[it.index].beat / bpb).toInt() }
            .filter { it.value.size >= 2 }
            .mapValues { (_, js) -> js.count { it.hit }.toDouble() / js.size }
        val trouble = byBar.minByOrNull { it.value }?.takeIf { it.value < 1.0 }
        return LaneSummary(
            notes = all.size,
            hits = hits.size,
            perfect = hits.count { it.verdict == Verdict.PERFECT },
            early = hits.count { it.verdict == Verdict.EARLY },
            late = hits.count { it.verdict == Verdict.LATE },
            missed = all.count { !it.hit },
            wrongNotes = wrongNotes,
            bestStreak = bestStreak,
            meanOffsetMs = if (hits.isEmpty()) 0.0 else hits.sumOf { it.offsetMs } / hits.size,
            byString = byString,
            troubleBar = trouble?.key,
            troubleBarAccuracy = trouble?.value ?: 1.0,
        )
    }
}

/**
 * Wait mode: the lesson waits until you play the right note. No clock, no band.
 * A note counts once the pitch ringing now sits on it (within [toleranceCents]) for [holdMs].
 * The same note twice in a row needs a fresh pick.
 */
class WaitTracker(
    val exercise: Exercise,
    private val toleranceCents: Double = 40.0,
    private val holdMs: Double = 80.0,
) {
    var index = 0
        private set
    val done: Boolean get() = index >= exercise.notes.size
    val target: TabNote? get() = exercise.notes.getOrNull(index)

    /** Wrong notes picked (a clear, steady pitch that wasn't the target). */
    var wrongNotes = 0
        private set
    /** Notes played right on the first try. */
    var firstTry = 0
        private set
    private var wrongThisNote = false
    private var onTargetSinceSec: Double? = null
    private var needFreshPick = false
    private var lastWrongMidi = -1
    private val noteTimes = mutableListOf<Double>()
    private var noteStartSec: Double? = null

    /**
     * Feed one listener reading at [nowSec] (any clock): the pitch now, and whether a new pick was heard.
     * Returns true when the target was played and the lesson moved on.
     */
    fun update(nowSec: Double, hz: Double, picked: Boolean): Boolean {
        val note = target ?: return false
        if (noteStartSec == null) noteStartSec = nowSec
        if (picked) {
            needFreshPick = false
            lastWrongMidi = -1
        }
        val onTarget = hz > 0 && abs(semitonesFrom(hz, note.midi)) * 100.0 <= toleranceCents
        if (!onTarget || needFreshPick) {
            onTargetSinceSec = null
            if (hz > 0 && !onTarget && picked) {
                val heard = nearestMidi(hz)
                if (heard != note.midi && heard != lastWrongMidi && abs(semitonesFrom(hz, note.midi)) > 0.6) {
                    wrongNotes++
                    wrongThisNote = true
                    lastWrongMidi = heard
                }
            }
            return false
        }
        val since = onTargetSinceSec ?: nowSec.also { onTargetSinceSec = it }
        if ((nowSec - since) * 1000.0 < holdMs) return false
        // Got it.
        if (!wrongThisNote) firstTry++
        noteTimes += nowSec - (noteStartSec ?: nowSec)
        index++
        wrongThisNote = false
        onTargetSinceSec = null
        noteStartSec = nowSec
        lastWrongMidi = -1
        val next = target
        needFreshPick = next != null && next.midi == note.midi
        return true
    }

    /** Average seconds from one note to the next. */
    val averageSeconds: Double get() = if (noteTimes.isEmpty()) 0.0 else noteTimes.average()

    /** Notes you found without a wrong note first, 0..1. */
    val firstTryRate: Double get() = if (index == 0) 0.0 else firstTry.toDouble() / index
}

/** Timing calibration: play along with the click; your average offset is the system's delay. */
object Calibration {
    const val CLICKS = 8

    /**
     * [pickSecs]: picks, in seconds from the first click. Each is compared with its nearest click;
     * picks far from any click (more than 40% of a beat) are ignored. Returns the median offset in
     * milliseconds, or null if fewer than 5 picks were usable or they were all over the place.
     */
    fun offsetMs(pickSecs: List<Double>, beatSec: Double): Double? {
        val offsets = pickSecs.mapNotNull { t ->
            val nearest = (t / beatSec).roundToInt()
            val off = t - nearest * beatSec
            if (nearest < 0 || abs(off) > beatSec * 0.4) null else off * 1000.0
        }.sorted()
        if (offsets.size < 5) return null
        val median = if (offsets.size % 2 == 1) offsets[offsets.size / 2]
        else (offsets[offsets.size / 2 - 1] + offsets[offsets.size / 2]) / 2.0
        // Too scattered to trust (more than ±60 ms around the median for most picks).
        val close = offsets.count { abs(it - median) <= 60.0 }
        if (close < offsets.size * 0.6) return null
        return median
    }
}
