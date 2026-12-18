package com.bcova.namplayer.audio

/**
 * Kotlin side of the C++ audio engine (see app/src/main/cpp/native-lib.cpp).
 *
 * Signal chain: guitar in -> input gain -> block 1 -> block 2 -> ... -> output gain -> headphones.
 * Each block is a .nam capture or a .wav impulse response, identified by an id the app picks.
 *
 * `loadBlock` is slow (it parses and warms up the model): call it off the main thread.
 * It returns null on success, or an error message.
 */
object NativeAudio {
    init {
        System.loadLibrary("ampengine")
    }

    external fun start(): Boolean
    external fun stop()
    external fun isRunning(): Boolean
    external fun statusText(): String

    external fun loadBlock(id: Long, path: String): String?
    external fun removeBlock(id: Long)
    /** Loads a block silently beside the playing chain (for gapless preset switching). Error or null. */
    external fun stageBlock(id: Long, path: String): String?
    /**
     * Swaps the whole chain to exactly [ids], in order, in one step; every other block is removed.
     * [lanes] holds each block's lane (0 main, 1 lane A, 2 lane B, 3 after the merge).
     */
    external fun replaceChain(ids: LongArray, lanes: IntArray, split: Boolean)
    /** Chain order, first to last, with each block's lane (see [replaceChain]). */
    external fun setRouting(ids: LongArray, lanes: IntArray, split: Boolean)
    /**
     * Where the two lanes meet. [balance] -1 (A only)..1 (B only); pans -1 (left)..1 (right);
     * [flipB] inverts lane B; [solo] 0 none, 1 A, 2 B; [monoOut] same signal on both sides.
     */
    external fun setLaneMix(balance: Float, panA: Float, panB: Float, flipB: Boolean, solo: Int, monoOut: Boolean)
    external fun setBlockEnabled(id: Long, enabled: Boolean)

    external fun setInputGainDb(db: Float)
    external fun setOutputGainDb(db: Float)
    external fun setNormalize(enabled: Boolean)
    /** Noise gate (like the NAM plugin). */
    external fun setGate(enabled: Boolean, thresholdDb: Float)
    /** EQ knobs 0..10, 5 = flat (like the NAM plugin's tone stack). */
    external fun setEq(enabled: Boolean, bass: Float, middle: Float, treble: Float)

    /** Audio devices (AudioDeviceInfo ids, 0 = automatic). Restarts audio if running. */
    external fun setDevices(inputId: Int, outputId: Int)
    /** Output buffer in bursts: 1 = lowest latency, 2 = normal, 4 = safest. */
    external fun setBufferBursts(bursts: Int)
    /** Estimated guitar-to-headphones delay in ms, or -1. */
    external fun roundTripLatencyMs(): Int

    external fun setBlockLevelDb(id: Long, db: Float)
    external fun setEqBeforeCab(before: Boolean)
    /** Like the NAM plugin's input calibration. [interfaceDbu] = dBu that reads 0 dBFS on your interface. */
    external fun setInputCalibration(enabled: Boolean, interfaceDbu: Float)

    /** Records the output to a 16-bit stereo WAV. Returns null or an error. */
    external fun startRecording(path: String): String?
    /** Returns the recorded length in seconds. */
    external fun stopRecording(): Double
    /** Seconds recorded so far, or -1 when not recording. */
    external fun recordingSeconds(): Double

    /** Exclusive (lowest latency) vs shared (other apps like YouTube can play too). */
    external fun setSharedMode(shared: Boolean)

    // ---- Practice tools
    /**
     * Metronome and jam tracks. groove: index into [jamCatalog] (0 = plain click);
     * key: 0 = C … 11 = B; progression: 0 = match the groove; autoFill: every N bars (0 = off).
     */
    external fun setJam(
        playing: Boolean, bpm: Float, groove: Int, beatsPerBar: Int, key: Int, progression: Int, chorus: Boolean,
        autoFill: Int, countIn: Boolean, humanize: Boolean, volume: Float, drums: Float, bass: Float, keys: Float,
    )
    /** Play a drum fill (this bar if there's time, else the next). */
    external fun jamFill()
    /** Start the jam again from the count-in / bar 1, even if it is already playing. */
    external fun jamRestart()
    /** [beat, bar]: beat -1 when stopped; bar -1 while counting in. */
    external fun jamPosition(): IntArray
    /** The chord playing now, e.g. "A7" ("" when none). */
    external fun jamChord(): String
    /** Groove / progression / key names, one per line (see JamCatalog.parse). */
    external fun jamCatalog(): String

    /** Trainer: listen for picked notes on the clean input. thresholdDb = quietest pick that counts. */
    external fun trainerListen(active: Boolean, thresholdDb: Float)
    /** See TrainerPoll.parse for the layout. */
    external fun trainerPoll(): DoubleArray

    external fun looperPrepare()
    /** 1 press, 2 stop/play, 3 undo, 4 clear. */
    external fun looperCommand(command: Int)
    external fun looperVolume(volume: Float)
    /** [state, length s, position s, layers, canUndo]. state: 0 empty, 1 rec, 2 play, 3 overdub, 4 stopped. */
    external fun looperStatus(): DoubleArray

    /** Opens a 48 kHz stereo 16-bit PCM file made by TrackLibrary. */
    external fun trackOpen(path: String): String?
    external fun trackClose()
    external fun trackPlay(playing: Boolean)
    external fun trackSeek(seconds: Double)
    /** Loop between a and b seconds; b <= a turns it off. */
    external fun trackLoop(a: Double, b: Double)
    external fun trackVolume(volume: Float)
    /** [playing, position s, duration s]. */
    external fun trackStatus(): DoubleArray

    /** Tuner mode: mutes the output and analyzes the input. */
    external fun setTunerActive(active: Boolean)
    /** [hz, clarity]. hz = 0 when there's no clear note. Call off the main thread. */
    external fun readTunerPitch(): FloatArray

    /** Peak level (linear) since the last call. */
    external fun takeInputPeak(): Float
    external fun takeOutputPeak(): Float
    /** Highest share of the audio time budget used since the last call (1.0 = 100%). */
    external fun takeCpuLoad(): Float
}
