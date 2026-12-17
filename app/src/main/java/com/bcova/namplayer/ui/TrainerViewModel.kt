package com.bcova.namplayer.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bcova.namplayer.audio.NativeAudio
import com.bcova.namplayer.trainer.Calibration
import com.bcova.namplayer.trainer.Exercise
import com.bcova.namplayer.trainer.ExerciseBest
import com.bcova.namplayer.trainer.Exercises
import com.bcova.namplayer.trainer.LaneScorer
import com.bcova.namplayer.trainer.LaneSummary
import com.bcova.namplayer.trainer.Streak
import com.bcova.namplayer.trainer.TodaysSession
import com.bcova.namplayer.trainer.TrainerPoll
import com.bcova.namplayer.trainer.TrainerProgress
import com.bcova.namplayer.trainer.WaitTracker
import com.bcova.namplayer.trainer.nearestMidi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

enum class TrainerPage { HOME, SETUP, PLAY, RESULTS }

enum class TrainerMode(val label: String, val blurb: String) {
    LANE("Tab lane", "Play along with the band. Every note is marked as you go."),
    WAIT("Wait mode", "No clock. The lesson waits for each right note."),
}

/** What the results page shows. */
data class TrainerResult(
    val exercise: Exercise,
    val mode: TrainerMode,
    val tempoPct: Int,
    val lane: LaneSummary? = null,
    val waitNotes: Int = 0,
    val waitFirstTryPct: Int = 0,
    val waitWrong: Int = 0,
    val waitAverageSec: Double = 0.0,
    val newBest: Boolean = false,
    val stoppedEarly: Boolean = false,
)

/**
 * The trainer. Think of it as a teacher with three tools:
 *   - ears: the native listener, which hears each pick with its exact time and pitch;
 *   - a band: the jam engine, which also keeps the clock (bar 1 starts at a known audio frame);
 *   - a scorecard: LaneScorer / WaitTracker, which compare what you played with the tab.
 */
class TrainerViewModel(app: Application) : AndroidViewModel(app) {
    val progress = TrainerProgress(app)

    var page by mutableStateOf(TrainerPage.HOME)
        private set
    var mode by mutableStateOf(TrainerMode.LANE)
        private set
    var exercise by mutableStateOf<Exercise?>(null)
        private set
    var tempoPct by mutableIntStateOf(100)
        private set
    var loop by mutableStateOf(false)
        private set
    /** Practice tab: show the trainer (true) or the jam/looper/tracks tools. */
    var showTrainer by mutableStateOf(app.getSharedPreferences("ampfield_trainer", 0).getBoolean("show_trainer", true))
        private set

    // ---- Live
    var running by mutableStateOf(false)
        private set
    /** Waiting for bar 1 (count-in), in beats still to go; 0 once playing. */
    var countInBeats by mutableIntStateOf(0)
        private set
    var levelDb by mutableFloatStateOf(-120f)
        private set
    /** Pitch ringing now (0 = none). */
    var pitchHz by mutableDoubleStateOf(0.0)
        private set
    /** The last note heard (MIDI), for "you played…". */
    var lastHeardMidi by mutableStateOf<Int?>(null)
        private set
    /** Bumps on every scoring change so the screen redraws. */
    var scoreTick by mutableIntStateOf(0)
        private set
    var scorer: LaneScorer? = null
        private set
    var waiter: WaitTracker? = null
        private set
    private var clockAnchorSec = 0.0
    private var clockAnchorNanos = 0L

    var result by mutableStateOf<TrainerResult?>(null)
        private set

    // ---- Setup
    var thresholdDb by mutableFloatStateOf(progress.thresholdDb)
        private set
    var latencyMs by mutableStateOf(progress.latencyMs)
        private set
    var backingVolume by mutableFloatStateOf(progress.backingVolume)
        private set
    /** Calibration: clicks left to play (0 = not calibrating). */
    var calibrationBeat by mutableIntStateOf(-1)
        private set
    var calibrationMessage by mutableStateOf<String?>(null)
        private set

    // ---- Home
    var streak by mutableStateOf(Streak(0, false))
        private set
    var playedToday by mutableIntStateOf(0)
        private set
    var today by mutableStateOf<List<Exercise>>(emptyList())
        private set
    private var bestsVersion by mutableIntStateOf(0)

    private var pollJob: Job? = null
    private var startFrame = -1L // engine frame when this run started
    private var leadBars = 0 // bars of click before the exercise (metronome only)
    private var sampleRate = 48000.0

    init {
        refreshHome()
    }

    fun best(id: String): ExerciseBest {
        bestsVersion // read, so the list recomposes after a run
        return progress.best(id)
    }

    private fun refreshHome() {
        streak = progress.streak()
        playedToday = progress.playedToday()
        today = TodaysSession.pick(progress::best, LocalDate.now().dayOfYear)
        bestsVersion++
    }

    fun selectSegment(trainer: Boolean) {
        showTrainer = trainer
        getApplication<Application>().getSharedPreferences("ampfield_trainer", 0).edit().putBoolean("show_trainer", trainer).apply()
    }

    // ---- Navigation

    /** Choose an exercise and mode; first time goes through setup. */
    fun open(ex: Exercise, m: TrainerMode) {
        exercise = ex
        mode = m
        result = null
        tempoPct = if (m == TrainerMode.LANE) defaultTempo(ex) else 100
        loop = false
        page = if (progress.setupDone) TrainerPage.PLAY else TrainerPage.SETUP
        if (page == TrainerPage.SETUP) startListening()
    }

    /** Start where you left off: slower at first, faster once you've passed it. */
    private fun defaultTempo(ex: Exercise): Int {
        val b = progress.best(ex.id)
        return when {
            b.tempoPct >= 100 -> 100
            b.tempoPct > 0 -> (b.tempoPct + 10).coerceAtMost(100)
            b.plays == 0 && ex.level >= 2 -> 80
            else -> 100
        }
    }

    fun openSetup() {
        stopRun(score = false)
        page = TrainerPage.SETUP
        startListening()
    }

    fun finishSetup() {
        stopCalibration()
        progress.setupDone = true
        page = if (exercise != null) TrainerPage.PLAY else TrainerPage.HOME
        if (page == TrainerPage.HOME) stopListening()
    }

    /** Back: leave the run / page. */
    fun back() {
        when (page) {
            TrainerPage.PLAY -> {
                if (running) stopRun(score = false)
                page = TrainerPage.HOME
                stopListening()
            }
            TrainerPage.SETUP -> {
                stopCalibration()
                stopListening()
                page = if (exercise != null && progress.setupDone) TrainerPage.PLAY else TrainerPage.HOME
            }
            TrainerPage.RESULTS -> page = TrainerPage.HOME
            TrainerPage.HOME -> Unit
        }
        if (page == TrainerPage.HOME) refreshHome()
    }

    fun playAgain(tempo: Int = tempoPct) {
        tempoPct = tempo.coerceIn(50, 120)
        page = TrainerPage.PLAY
    }

    /** From the results: loop the worst bar (and its neighbor) slower. */
    fun practiceTroubleSpot() {
        val r = result ?: return
        val bar = r.lane?.troubleBar ?: return
        val ex = Exercises.byId(r.exercise.id.substringBefore('@')) ?: r.exercise
        val from = bar.coerceAtMost(ex.bars - 1)
        val to = (from + 2).coerceAtMost(ex.bars)
        exercise = ex.slice(from, to)
        mode = TrainerMode.LANE
        tempoPct = (r.tempoPct - 20).coerceAtLeast(50)
        loop = true
        page = TrainerPage.PLAY
    }

    fun changeTempo(delta: Int) {
        val wasRunning = running
        if (wasRunning) stopRun(score = false)
        tempoPct = (tempoPct + delta).coerceIn(50, 120)
        if (wasRunning) start()
    }

    fun toggleLoop() {
        loop = !loop
        if (running) {
            stopRun(score = false)
            start()
        }
    }

    // ---- Settings

    fun updateThreshold(db: Float) {
        thresholdDb = db.coerceIn(-70f, -25f)
        progress.thresholdDb = thresholdDb
        if (pollJob != null) NativeAudio.trainerListen(true, thresholdDb)
    }

    fun updateBackingVolume(v: Float) {
        backingVolume = v.coerceIn(0f, 1f)
        progress.backingVolume = backingVolume
    }

    // ---- Running

    /** Start the exercise (lane: band + count-in; wait: just listening). */
    fun start() {
        val ex = exercise ?: return
        result = null
        lastHeardMidi = null
        startListening()
        val first = TrainerPoll.parse(NativeAudio.trainerPoll())
        sampleRate = first?.sampleRate ?: 48000.0
        startFrame = first?.frame ?: 0L
        when (mode) {
            TrainerMode.LANE -> {
                val bpm = ex.bpm * tempoPct / 100.0
                scorer = LaneScorer(ex, bpm, loop)
                waiter = null
                leadBars = if (ex.groove == 0) 1 else 0
                countInBeats = ex.beatsPerBar
                setJam(ex, bpm.toFloat(), playing = true)
                NativeAudio.jamRestart() // a fresh bar 1, even if the band never stopped
                clockAnchorSec = -ex.beatsPerBar * 60.0 / bpm
                clockAnchorNanos = System.nanoTime()
            }
            TrainerMode.WAIT -> {
                scorer = null
                waiter = WaitTracker(ex)
                countInBeats = 0
                setJam(ex, ex.bpm.toFloat(), playing = false)
            }
        }
        running = true
        scoreTick++
    }

    /** Stop the run. score = true shows the results for what was played. */
    fun stopRun(score: Boolean) {
        if (!running) return
        running = false
        countInBeats = 0
        exercise?.let { setJam(it, 100f, playing = false) }
        if (score) finish(stoppedEarly = true)
    }

    private fun setJam(ex: Exercise, bpm: Float, playing: Boolean) {
        // Tight drums (no human feel) and no automatic fills: the band is your timing reference.
        NativeAudio.setJam(
            playing, bpm, ex.groove, ex.beatsPerBar, ex.key, ex.progression, false, 0, ex.groove != 0, false,
            backingVolume, 1.0f, 0.9f, 0.6f,
        )
    }

    private fun latencySec(): Double {
        val ms = latencyMs ?: NativeAudio.roundTripLatencyMs().toDouble().takeIf { it > 0 } ?: 0.0
        return ms / 1000.0
    }

    /** Seconds from bar 1 of the exercise, as you hear it now (smooth, for drawing the lane). */
    fun songTimeAt(nanos: Long): Double {
        if (!running) return clockAnchorSec
        val dt = ((nanos - clockAnchorNanos) / 1e9).coerceIn(0.0, 0.1)
        return clockAnchorSec + dt
    }

    private fun startListening() {
        NativeAudio.trainerListen(true, thresholdDb)
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val p = TrainerPoll.parse(NativeAudio.trainerPoll())
                if (p != null) withContext(Dispatchers.Main) { onPoll(p) }
                delay(16)
            }
        }
    }

    private fun stopListening() {
        pollJob?.cancel()
        pollJob = null
        NativeAudio.trainerListen(false, thresholdDb)
        levelDb = -120f
        pitchHz = 0.0
    }

    private fun onPoll(p: TrainerPoll) {
        sampleRate = p.sampleRate
        levelDb = p.levelDb.toFloat()
        pitchHz = p.hz
        p.notes.lastOrNull { it.hz > 0 }?.let { lastHeardMidi = nearestMidi(it.hz) }
        if (calibrationBeat >= 0) {
            onCalibrationPoll(p)
            return
        }
        if (!running) return
        when (mode) {
            TrainerMode.LANE -> onLanePoll(p)
            TrainerMode.WAIT -> onWaitPoll(p)
        }
    }

    private fun onLanePoll(p: TrainerPoll) {
        val ex = exercise ?: return
        val s = scorer ?: return
        val barFrames = ex.beatsPerBar * s.beatSec * sampleRate
        // Bar 1 of the band: known once the jam reaches it; until then, predicted from when we pressed play.
        val bar0 = if (p.bar0Frame >= startFrame && p.bar0Frame >= 0) p.bar0Frame.toDouble()
        else startFrame + (if (ex.groove == 0) 0.0 else barFrames)
        val t0 = bar0 + leadBars * barFrames
        val latency = latencySec()
        val engineSec = (p.frame - t0) / sampleRate
        // Drawing: what you're hearing now (the output side of the delay, roughly half of it).
        clockAnchorSec = engineSec - latency * 0.5
        clockAnchorNanos = System.nanoTime()
        countInBeats = if (engineSec < 0) kotlin.math.ceil(-engineSec / s.beatSec).toInt() else 0
        var changed = false
        for (n in p.notes) {
            val t = (n.frame - t0) / sampleRate - latency
            s.onHeard(t, n.hz)
            changed = true
        }
        // Picks reach us a little late (latency + the pitch window), so give them time before calling a miss.
        if (s.advance(engineSec - latency - 0.08).isNotEmpty()) changed = true
        if (changed) scoreTick++
        if (s.finished(engineSec - latency - 0.08)) {
            running = false
            setJam(ex, 100f, playing = false)
            finish(stoppedEarly = false)
        }
    }

    private fun onWaitPoll(p: TrainerPoll) {
        val w = waiter ?: return
        val now = System.nanoTime() / 1e9
        if (w.update(now, p.hz, picked = p.notes.isNotEmpty())) scoreTick++
        if (p.notes.isNotEmpty()) scoreTick++
        if (w.done) {
            running = false
            finish(stoppedEarly = false)
        }
    }

    private fun finish(stoppedEarly: Boolean) {
        val ex = exercise ?: return
        val r = when (mode) {
            TrainerMode.LANE -> {
                val s = scorer ?: return
                val sum = s.summary()
                if (sum.notes == 0) {
                    page = TrainerPage.PLAY
                    return
                }
                val pct = (sum.accuracy * 100).roundToInt()
                // A partial run or a loop of a slice still counts for the streak, not for the best score.
                val full = !stoppedEarly && !loop && !ex.id.contains('@')
                val newBest = if (full) progress.record(ex.id, pct, tempoPct) else {
                    progress.markPlayed(); false
                }
                TrainerResult(ex, mode, tempoPct, lane = sum, newBest = newBest, stoppedEarly = stoppedEarly)
            }
            TrainerMode.WAIT -> {
                val w = waiter ?: return
                if (w.index == 0) {
                    page = TrainerPage.PLAY
                    return
                }
                progress.markPlayed()
                TrainerResult(
                    ex, mode, 100, waitNotes = w.index, waitFirstTryPct = (w.firstTryRate * 100).roundToInt(),
                    waitWrong = w.wrongNotes, waitAverageSec = w.averageSeconds, stoppedEarly = stoppedEarly,
                )
            }
        }
        result = r
        page = TrainerPage.RESULTS
        stopListening()
        refreshHome()
    }

    // ---- Timing calibration: pick a muted string on every click.

    private var calibrationBar0 = -1L
    private val calibrationPicks = mutableListOf<Long>()
    private val calibrationBpm = 75.0

    fun startCalibration() {
        startListening()
        calibrationMessage = null
        calibrationPicks.clear()
        val first = TrainerPoll.parse(NativeAudio.trainerPoll())
        startFrame = first?.frame ?: 0L
        calibrationBar0 = -1L
        calibrationBeat = 0
        NativeAudio.setJam(true, calibrationBpm.toFloat(), 0, 4, 0, 1, false, 0, false, false, backingVolume.coerceAtLeast(0.6f), 1f, 0f, 0f)
        NativeAudio.jamRestart()
    }

    fun stopCalibration() {
        if (calibrationBeat < 0) return
        calibrationBeat = -1
        NativeAudio.setJam(false, calibrationBpm.toFloat(), 0, 4, 0, 1, false, 0, false, false, 0.7f, 1f, 0f, 0f)
    }

    fun resetCalibration() {
        latencyMs = null
        progress.latencyMs = null
        calibrationMessage = "Using the phone's own estimate."
    }

    private fun onCalibrationPoll(p: TrainerPoll) {
        if (calibrationBar0 < 0) {
            if (p.bar0Frame >= startFrame && p.bar0Frame >= 0) calibrationBar0 = p.bar0Frame else return
        }
        val beatSec = 60.0 / calibrationBpm
        p.notes.forEach { calibrationPicks += it.frame }
        val elapsed = (p.frame - calibrationBar0) / sampleRate
        val warmup = 2 // clicks to settle in before counting
        val total = warmup + Calibration.CLICKS
        calibrationBeat = (elapsed / beatSec).toInt().coerceIn(0, total) + 1
        if (elapsed < (total + 0.6) * beatSec) return
        stopCalibration()
        val picks = calibrationPicks.map { (it - calibrationBar0) / sampleRate }.filter { it > (warmup - 0.5) * beatSec }
        val ms = Calibration.offsetMs(picks, beatSec)
        if (ms == null || ms < -20 || ms > 400) {
            calibrationMessage = "Couldn't get a steady reading (${picks.size} picks heard). Try again: one pick on every click."
        } else {
            latencyMs = ms
            progress.latencyMs = ms
            calibrationMessage = "Done: your rig's delay is ${ms.roundToInt()} ms. Timing is now judged on what you hear."
        }
    }

    override fun onCleared() {
        stopCalibration()
        if (running) stopRun(score = false)
        stopListening()
    }
}
