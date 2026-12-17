package com.bcova.namplayer.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TrainerTest {

    private fun hz(n: TabNote) = Guitar.hzOf(n.midi)

    @Test
    fun exercisesAreWellFormed() {
        val ids = mutableSetOf<String>()
        for (ex in Exercises.ALL) {
            assertTrue("unique id ${ex.id}", ids.add(ex.id))
            assertTrue("${ex.id} has notes", ex.notes.isNotEmpty())
            var last = -1.0
            for (n in ex.notes) {
                assertTrue("${ex.id}: string ${n.string}", n.string in 0..5)
                assertTrue("${ex.id}: fret ${n.fret}", n.fret in 0..15)
                assertTrue("${ex.id}: notes in order", n.beat > last)
                assertTrue("${ex.id}: note at ${n.beat} inside ${ex.bars} bars", n.beat + 1e-9 < ex.lengthBeats)
                last = n.beat
            }
            assertTrue("${ex.id}: level", ex.level in 1..3)
        }
        TrainerPath.entries.forEach { assertTrue(Exercises.inPath(it).isNotEmpty()) }
    }

    @Test
    fun guitarNotes() {
        assertEquals(40, Guitar.midi(5, 0)) // low E
        assertEquals(69, Guitar.midi(0, 5)) // A440
        assertEquals(440.0, Guitar.hzOf(69), 1e-9)
        assertEquals("A", Guitar.noteName(45))
        assertTrue(pitchMatches(110.0, 45))
        assertTrue(pitchMatches(220.0, 45)) // octave slip is forgiven
        assertFalse(pitchMatches(116.5, 45)) // a semitone off is not
    }

    @Test
    fun boogieFollowsTheChords() {
        val boogie = Exercises.byId("boogie")!!
        val bar5 = boogie.notes.filter { it.beat >= 16 && it.beat < 20 }
        assertEquals(50, bar5.first().midi) // D in bar 5
        val bar9 = boogie.notes.first { it.beat >= 32 }
        assertEquals(40, bar9.midi) // E in bar 9
        // Swung: the off-beat lands at 2/3 of the beat.
        assertEquals(2.0 / 3.0, boogie.notes[1].beat, 1e-9)
    }

    @Test
    fun sliceAndLookup() {
        val boogie = Exercises.byId("boogie")!!
        val part = boogie.slice(4, 6)
        assertEquals(2, part.bars)
        assertEquals(16, part.notes.size)
        assertEquals(0.0, part.notes.first().beat, 1e-9)
        assertEquals(50, part.notes.first().midi)
        val again = Exercises.byId(part.id)!!
        assertEquals(part.notes, again.notes)
    }

    @Test
    fun pollParses() {
        val v = doubleArrayOf(48000.0, 24000.0, 48000.0, 110.0, 0.9, -30.0, 2.0, 30000.0, 82.4, 0.95, -20.0, 40000.0, 0.0, 0.0, -40.0)
        val p = TrainerPoll.parse(v)!!
        assertEquals(24000L, p.bar0Frame)
        assertEquals(2, p.notes.size)
        assertEquals(40000L, p.notes[1].frame)
        assertNull(TrainerPoll.parse(doubleArrayOf(1.0, 2.0)))
        assertNull(TrainerPoll.parse(doubleArrayOf(0.0, 0.0, 48000.0, 0.0, 0.0, 0.0, 3.0)))
    }

    @Test
    fun perfectRun() {
        val ex = Exercises.byId("pent-minor")!!
        val s = LaneScorer(ex, ex.bpm.toDouble(), loop = false)
        for (n in ex.notes) {
            val t = n.beat * s.beatSec
            s.advance(t)
            assertEquals(Verdict.PERFECT, s.onHeard(t + 0.01, hz(n))?.verdict)
        }
        s.advance(s.lengthSec + 1.0)
        assertTrue(s.finished(s.lengthSec + 1.0))
        val sum = s.summary()
        assertEquals(ex.notes.size, sum.notes)
        assertEquals(1.0, sum.accuracy, 1e-9)
        assertEquals(ex.notes.size, sum.bestStreak)
        assertEquals(10.0, sum.meanOffsetMs, 1e-6)
        assertNull(sum.troubleBar)
    }

    @Test
    fun earlyLateWrongAndMissed() {
        val ex = Exercises.byId("open")!! // one note a beat, 60 bpm: a note every second
        val s = LaneScorer(ex, 60.0, loop = false)
        val n = ex.notes
        assertEquals(Verdict.EARLY, s.onHeard(-0.08, hz(n[0]))?.verdict)
        assertEquals(Verdict.LATE, s.onHeard(1.1, hz(n[1]))?.verdict)
        // Wrong pitch at the right time: not a hit, counts as a wrong note.
        assertNull(s.onHeard(2.0, hz(n[1]) * 1.06))
        assertEquals(1, s.wrongNotes)
        // Too late for note 3 (and nothing else nearby): wrong note, not a hit.
        assertNull(s.onHeard(2.3, hz(n[2])))
        val misses = s.advance(3.1)
        assertEquals(listOf(2), misses.map { it.index }) // note 3 missed; note 4 still open
        assertEquals(Verdict.PERFECT, s.onHeard(3.0, 0.0)?.verdict) // unclear pitch: timing alone
        s.advance(20.0)
        val sum = s.summary()
        assertEquals(n.size, sum.notes)
        assertEquals(3, sum.hits)
        assertEquals(n.size - 3, sum.missed)
        assertEquals(2, sum.bestStreak)
        assertNotNull(sum.troubleBar)
        assertEquals(0.5, sum.byString[5]!!, 1e-9) // low E: first hit, last missed
    }

    @Test
    fun loopModeKeepsGoing() {
        val ex = Exercises.byId("open")!!
        val s = LaneScorer(ex, 60.0, loop = true)
        val n0 = ex.notes[0]
        // Pass 2, first note.
        val j = s.onHeard(2 * s.lengthSec + 0.005, hz(n0))!!
        assertEquals(2, j.pass)
        assertEquals(0, j.index)
        assertFalse(s.finished(1000.0))
        val misses = s.advance(s.lengthSec * 2 + 0.5)
        assertEquals(ex.notes.size * 2, misses.size) // passes 0 and 1 entirely
    }

    @Test
    fun waitModeWaitsForTheRightNote() {
        val ex = Exercise("t", "t", "t", TrainerPath.WARMUPS, 1, 60, 1, listOf(TabNote(0.0, 4, 0), TabNote(1.0, 4, 0), TabNote(2.0, 4, 2)))
        val w = WaitTracker(ex)
        assertFalse(w.update(0.0, 116.5, picked = true)) // A♯: wrong
        assertEquals(1, w.wrongNotes)
        assertFalse(w.update(0.1, 110.0, picked = true))
        assertFalse(w.update(0.15, 110.5, picked = false)) // held 50 ms
        assertTrue(w.update(0.19, 110.0, picked = false)) // held 90 ms
        assertEquals(1, w.index)
        // Same note again: still ringing doesn't count, a new pick does.
        assertFalse(w.update(0.5, 110.0, picked = false))
        assertFalse(w.update(0.7, 110.0, picked = false))
        assertFalse(w.update(0.8, 110.0, picked = true))
        assertTrue(w.update(0.9, 110.0, picked = false))
        assertEquals(2, w.index)
        // B: a slightly sharp B (30 cents) is fine.
        assertFalse(w.update(1.0, 123.47 * 1.0175, picked = true))
        assertTrue(w.update(1.1, 123.47 * 1.0175, picked = false))
        assertTrue(w.done)
        assertEquals(2, w.firstTry)
    }

    @Test
    fun calibration() {
        val beat = 0.8
        val picks = listOf(0.12, 0.92, 1.71, 2.53, 3.32, 4.11, 4.93, 5.72)
        assertEquals(120.0, Calibration.offsetMs(picks, beat)!!, 6.0)
        assertNull(Calibration.offsetMs(listOf(0.1, 0.9), beat))
        // All over the place: not trusted.
        assertNull(Calibration.offsetMs(listOf(0.0, 0.9, 1.4, 2.1, 3.5, 4.3, 4.9, 5.4), beat))
    }

    @Test
    fun streaks() {
        val today = LocalDate.of(2026, 12, 17)
        assertEquals(1, StreakMath.after(null, 0, today))
        assertEquals(4, StreakMath.after(today.minusDays(1), 3, today))
        assertEquals(3, StreakMath.after(today, 3, today))
        assertEquals(1, StreakMath.after(today.minusDays(3), 9, today))
        assertEquals(Streak(5, false), StreakMath.current(today.minusDays(1), 5, today))
        assertEquals(Streak(0, false), StreakMath.current(today.minusDays(2), 5, today))
    }

    @Test
    fun todaysSessionHasOneOfEach() {
        val picks = TodaysSession.pick({ ExerciseBest() }, 100)
        assertEquals(TrainerPath.entries.toList(), picks.map { it.path })
    }
}
