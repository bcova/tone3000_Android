package com.bcova.namplayer.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bcova.namplayer.audio.BackingTrack
import com.bcova.namplayer.audio.JamCatalog
import com.bcova.namplayer.audio.NativeAudio
import com.bcova.namplayer.audio.PedalController
import com.bcova.namplayer.audio.TrackLibrary
import com.bcova.namplayer.rig.PedalAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LooperState(val label: String) {
    EMPTY("Empty"), RECORDING("Recording"), PLAYING("Playing"), OVERDUBBING("Overdubbing"), STOPPED("Stopped")
}

/** Metronome + jam tracks (drums, bass, keys), looper, and backing tracks. */
class PracticeViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ampfield_practice", 0)
    private val library = TrackLibrary(app)

    // ---- Metronome / jam tracks
    /** Groove, progression and key names from the engine. */
    val catalog: JamCatalog = runCatching { JamCatalog.parse(NativeAudio.jamCatalog()) }.getOrDefault(JamCatalog.EMPTY)
    var rhythmOn by mutableStateOf(false)
        private set
    var bpm by mutableFloatStateOf(prefs.getFloat("bpm", 100f))
        private set
    var groove by mutableIntStateOf(loadGroove())
        private set
    var beatsPerBar by mutableIntStateOf(prefs.getInt("beats", 4))
        private set
    var key by mutableIntStateOf(prefs.getInt("jam_key", 4)) // E
        private set
    var progression by mutableIntStateOf(prefs.getInt("jam_progression", 0)) // match the groove
        private set
    var chorus by mutableStateOf(false)
        private set
    var autoFill by mutableIntStateOf(prefs.getInt("jam_autofill", 8))
        private set
    var countIn by mutableStateOf(prefs.getBoolean("jam_countin", true))
        private set
    var humanize by mutableStateOf(prefs.getBoolean("jam_humanize", true))
        private set
    var rhythmVolume by mutableFloatStateOf(prefs.getFloat("rhythm_volume", 0.7f))
        private set
    var drumMix by mutableFloatStateOf(prefs.getFloat("jam_drums", 1.0f))
        private set
    var bassMix by mutableFloatStateOf(prefs.getFloat("jam_bass", 0.9f))
        private set
    var keysMix by mutableFloatStateOf(prefs.getFloat("jam_keys", 0.6f))
        private set
    var beat by mutableIntStateOf(-1)
        private set
    /** Bar within the progression (0-based), -1 while counting in or stopped. */
    var bar by mutableIntStateOf(-1)
        private set
    var chord by mutableStateOf("")
        private set
    val isMetronome: Boolean get() = groove == 0
    private val taps = ArrayDeque<Long>()

    // ---- Looper
    var looperState by mutableStateOf(LooperState.EMPTY)
        private set
    var loopLength by mutableDoubleStateOf(0.0)
        private set
    var loopPosition by mutableDoubleStateOf(0.0)
        private set
    var loopLayers by mutableIntStateOf(0)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var looperVolume by mutableFloatStateOf(1f)
        private set

    // ---- Backing tracks
    val tracks = mutableStateListOf<BackingTrack>()
    var currentTrack by mutableStateOf<BackingTrack?>(null)
        private set
    var trackPlaying by mutableStateOf(false)
        private set
    var trackPosition by mutableDoubleStateOf(0.0)
        private set
    var trackDuration by mutableDoubleStateOf(0.0)
        private set
    var trackVolume by mutableFloatStateOf(prefs.getFloat("track_volume", 0.8f))
        private set
    /** A-B loop points in seconds, or null. */
    var loopA by mutableStateOf<Double?>(null)
        private set
    var loopB by mutableStateOf<Double?>(null)
        private set
    /** 0..1 while converting a song, else null. */
    var importProgress by mutableStateOf<Float?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    init {
        pushRhythm()
        NativeAudio.trackVolume(trackVolume)
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { library.list() }
            tracks.addAll(list)
        }
        viewModelScope.launch {
            // Poll the engine for the UI: beat light, looper and track positions.
            while (isActive) {
                val position = NativeAudio.jamPosition()
                beat = position[0]
                bar = position[1]
                chord = if (rhythmOn && !isMetronome) NativeAudio.jamChord() else ""
                val l = NativeAudio.looperStatus()
                looperState = LooperState.entries.getOrElse(l[0].toInt()) { LooperState.EMPTY }
                loopLength = l[1]
                loopPosition = l[2]
                loopLayers = l[3].toInt()
                canUndo = l[4] > 0.5
                val t = NativeAudio.trackStatus()
                trackPlaying = t[0] > 0.5
                trackPosition = t[1]
                trackDuration = t[2]
                delay(40)
            }
        }
        viewModelScope.launch {
            PedalController.get(app).actions.collect { action ->
                when (action) {
                    PedalAction.LOOPER -> looperPress()
                    PedalAction.LOOPER_STOP -> looperStopPlay()
                    PedalAction.LOOPER_UNDO -> looperUndo()
                    PedalAction.METRONOME -> toggleRhythm()
                    PedalAction.TRACK -> toggleTrack()
                    PedalAction.JAM_FILL -> fill()
                    PedalAction.JAM_SECTION -> toggleChorus()
                    else -> Unit
                }
            }
        }
    }

    fun dismissMessage() {
        message = null
    }

    // ---- Metronome / drums

    fun toggleRhythm() {
        rhythmOn = !rhythmOn
        pushRhythm()
    }

    fun updateBpm(value: Float) {
        bpm = value.coerceIn(30f, 300f)
        pushRhythm()
    }

    /** Tap the beat a few times; the tempo follows. */
    fun tapTempo() {
        val now = System.currentTimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.addLast(now)
        while (taps.size > 5) taps.removeFirst()
        if (taps.size >= 2) {
            val avg = (taps.last() - taps.first()).toDouble() / (taps.size - 1)
            updateBpm(Math.round(60_000.0 / avg).toFloat())
        }
    }

    fun updateGroove(index: Int) {
        groove = index.coerceIn(0, catalog.grooves.size - 1)
        pushRhythm()
    }

    /** Pick a style group; keeps the current groove if it's already in that group. */
    fun selectGroup(group: String) {
        if (catalog.groove(groove).group == group) return
        catalog.groovesIn(group).firstOrNull()?.let { updateGroove(it.index) }
    }

    /** Set the tempo the current groove was written for. */
    fun useSuggestedBpm() = updateBpm(catalog.groove(groove).bpm.toFloat())

    fun updateBeats(beats: Int) {
        beatsPerBar = beats.coerceIn(1, 12)
        pushRhythm()
    }

    fun updateKey(k: Int) {
        key = k.mod(12)
        pushRhythm()
    }

    fun updateProgression(p: Int) {
        progression = p.coerceIn(0, catalog.progressions.size - 1)
        pushRhythm()
    }

    /** Verse ↔ chorus. The drummer plays a fill into the new section. */
    fun toggleChorus() {
        chorus = !chorus
        pushRhythm()
    }

    fun fill() = NativeAudio.jamFill()

    fun updateAutoFill(everyBars: Int) {
        autoFill = everyBars
        pushRhythm()
    }

    fun toggleCountIn() {
        countIn = !countIn
        pushRhythm()
    }

    fun toggleHumanize() {
        humanize = !humanize
        pushRhythm()
    }

    fun updateRhythmVolume(v: Float) {
        rhythmVolume = v
        pushRhythm()
    }

    fun updateMix(drums: Float = drumMix, bass: Float = bassMix, keys: Float = keysMix) {
        drumMix = drums
        bassMix = bass
        keysMix = keys
        pushRhythm()
    }

    private fun pushRhythm(playing: Boolean = rhythmOn) {
        NativeAudio.setJam(
            playing, bpm, groove, beatsPerBar, key, progression, chorus, autoFill, countIn, humanize,
            rhythmVolume, drumMix, bassMix, keysMix,
        )
        prefs.edit {
            putFloat("bpm", bpm)
            putInt("groove", groove)
            putInt("beats", beatsPerBar)
            putInt("jam_key", key)
            putInt("jam_progression", progression)
            putInt("jam_autofill", autoFill)
            putBoolean("jam_countin", countIn)
            putBoolean("jam_humanize", humanize)
            putFloat("rhythm_volume", rhythmVolume)
            putFloat("jam_drums", drumMix)
            putFloat("jam_bass", bassMix)
            putFloat("jam_keys", keysMix)
        }
    }

    /** The saved groove; older versions saved one of 7 drum styles, mapped here to the closest groove. */
    private fun loadGroove(): Int {
        val saved = if (prefs.contains("groove")) prefs.getInt("groove", 0)
        else when (prefs.getInt("style", 0)) {
            1 -> 1 // rock
            2 -> 11 // funk
            3 -> 9 // shuffle
            4 -> 3 // half-time
            5 -> 14 // ballad
            6 -> 5 // metal
            else -> 0
        }
        return saved.coerceIn(0, catalog.grooves.size - 1)
    }

    // ---- Looper

    private var looperReady = false

    private fun ensureLooper() {
        if (!looperReady) {
            NativeAudio.looperPrepare() // reserves ~50 MB the first time
            looperReady = true
        }
    }

    fun looperPress() {
        ensureLooper()
        NativeAudio.looperCommand(1)
    }

    fun looperStopPlay() {
        ensureLooper()
        NativeAudio.looperCommand(2)
    }

    fun looperUndo() = NativeAudio.looperCommand(3)

    fun looperClear() = NativeAudio.looperCommand(4)

    fun updateLooperVolume(v: Float) {
        looperVolume = v
        NativeAudio.looperVolume(v)
    }

    // ---- Backing tracks

    fun importTrack(uri: Uri) {
        if (importProgress != null) return
        viewModelScope.launch {
            importProgress = 0f
            val result = withContext(Dispatchers.IO) {
                runCatching { library.import(uri) { p -> importProgress = p } }
            }
            importProgress = null
            result.onSuccess { t ->
                tracks += t
                selectTrack(t)
            }.onFailure { message = "Couldn't add that song: ${it.message ?: "unsupported file"}" }
        }
    }

    fun selectTrack(track: BackingTrack) {
        NativeAudio.trackPlay(false)
        NativeAudio.trackOpen(library.pcmFile(track).path)?.let {
            message = it
            return
        }
        currentTrack = track
        loopA = null
        loopB = null
    }

    fun deleteTrack(track: BackingTrack) {
        if (currentTrack?.id == track.id) {
            NativeAudio.trackClose()
            currentTrack = null
        }
        tracks.removeAll { it.id == track.id }
        viewModelScope.launch(Dispatchers.IO) { library.delete(track) }
    }

    fun toggleTrack() {
        if (currentTrack == null) return
        if (!trackPlaying && trackDuration > 0 && trackPosition >= trackDuration - 0.1) NativeAudio.trackSeek(loopA ?: 0.0)
        NativeAudio.trackPlay(!trackPlaying)
    }

    fun seekTrack(seconds: Double) = NativeAudio.trackSeek(seconds)

    fun skip(deltaSeconds: Double) = NativeAudio.trackSeek((trackPosition + deltaSeconds).coerceIn(0.0, trackDuration))

    fun updateTrackVolume(v: Float) {
        trackVolume = v
        NativeAudio.trackVolume(v)
        prefs.edit { putFloat("track_volume", v) }
    }

    /** Tap once to set A (start), again to set B (end) and start looping, again to clear. */
    fun loopButton() {
        when {
            loopA == null -> loopA = trackPosition
            loopB == null -> {
                val a = loopA!!
                if (trackPosition > a + 0.25) {
                    loopB = trackPosition
                    NativeAudio.trackLoop(a, trackPosition)
                } else {
                    loopA = null // too short: start over
                }
            }
            else -> {
                loopA = null
                loopB = null
                NativeAudio.trackLoop(0.0, 0.0)
            }
        }
    }

    override fun onCleared() {
        pushRhythm(playing = false)
        NativeAudio.trackPlay(false)
        super.onCleared()
    }
}
