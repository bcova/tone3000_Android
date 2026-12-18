package com.bcova.namplayer.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bcova.namplayer.audio.AudioService
import com.bcova.namplayer.audio.Devices
import com.bcova.namplayer.audio.NativeAudio
import com.bcova.namplayer.audio.PedalController
import com.bcova.namplayer.rig.AppSettings
import com.bcova.namplayer.rig.DeviceChoice
import com.bcova.namplayer.rig.PedalAction
import com.bcova.namplayer.rig.Lane
import com.bcova.namplayer.rig.LoadedTone
import com.bcova.namplayer.rig.Preset
import com.bcova.namplayer.rig.Recording
import com.bcova.namplayer.rig.Recordings
import com.bcova.namplayer.rig.RigState
import com.bcova.namplayer.rig.RigStore
import com.bcova.namplayer.rig.Routing
import com.bcova.namplayer.rig.SavedBlock
import com.bcova.namplayer.rig.SavedSession
import com.bcova.namplayer.rig.TunerReading
import com.bcova.namplayer.rig.noteFor
import com.bcova.namplayer.t3k.BlockKind
import com.bcova.namplayer.t3k.BlockTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.log10
import kotlin.math.max

/** One block in the signal chain. It's empty until a .nam or .wav file is loaded into it. */
class ChainBlock(val id: Long, val kind: BlockKind) {
    var fileName by mutableStateOf<String?>(null)
    var file by mutableStateOf<String?>(null) // name inside the tone library
    var tone by mutableStateOf<LoadedTone?>(null) // null when loaded from a phone file
    var enabled by mutableStateOf(true)
    var levelDb by mutableFloatStateOf(0f)
    var loading by mutableStateOf(false)
    var lane by mutableStateOf(Lane.MAIN)
    val isEmpty: Boolean get() = fileName == null
}

@OptIn(FlowPreview::class)
class AmpViewModel(app: Application) : AndroidViewModel(app) {

    private val store = RigStore(app.filesDir)
    val settings = AppSettings(app)

    // ---- App settings (not part of presets)
    var bufferBursts by mutableIntStateOf(settings.bufferBursts)
        private set
    var calibrate by mutableStateOf(settings.calibrate)
        private set
    var interfaceDbu by mutableFloatStateOf(settings.interfaceDbu)
        private set
    var eqBeforeCab by mutableStateOf(settings.eqBeforeCab)
        private set
    var sharedAudio by mutableStateOf(settings.sharedAudio)
        private set
    var inputDevice by mutableStateOf(settings.inputDevice)
        private set
    var outputDevice by mutableStateOf(settings.outputDevice)
        private set
    /** Guitar-to-headphones delay in ms, or -1 if unknown. */
    var latencyMs by mutableIntStateOf(-1)
        private set

    // ---- Recording
    /** Seconds recorded so far, or null when not recording. */
    var recordingSeconds by mutableStateOf<Double?>(null)
        private set
    /** The last finished recording, for the Share button. */
    var lastRecording by mutableStateOf<Recording?>(null)
        private set
    /** Rig changes (loading, presets) happen one at a time. */
    private val rigLock = Mutex()

    /** The chain, first to last. */
    val blocks = mutableStateListOf<ChainBlock>()
    private var nextId = 1L

    var running by mutableStateOf(false)
        private set
    var status by mutableStateOf("Stopped")
        private set
    var message by mutableStateOf<String?>(null)
        private set
    /** True while the last setup is being restored at startup. */
    var restoring by mutableStateOf(true)
        private set

    var inputGainDb by mutableFloatStateOf(0f)
        private set
    var outputGainDb by mutableFloatStateOf(-6f)
        private set
    var normalize by mutableStateOf(true)
        private set

    // Noise gate and EQ (like the NAM plugin)
    var gateEnabled by mutableStateOf(false)
        private set
    var gateThresholdDb by mutableFloatStateOf(-60f)
        private set
    var eqEnabled by mutableStateOf(true)
        private set
    var bass by mutableFloatStateOf(5f)
        private set
    var middle by mutableFloatStateOf(5f)
        private set
    var treble by mutableFloatStateOf(5f)
        private set

    /** Branch and merge (saved in presets). */
    var routing by mutableStateOf(Routing())
        private set
    /** Listen to one lane only: 0 none, 1 A, 2 B. Not saved, so a preset never loads half silent. */
    var solo by mutableIntStateOf(0)
        private set

    // Presets
    val presets = mutableStateListOf<Preset>()
    var currentPresetId by mutableStateOf<String?>(null)
        private set
    val currentPreset: Preset? get() = presets.firstOrNull { it.id == currentPresetId }
    /** The current sound differs from the selected preset. */
    val presetModified: Boolean get() = currentPreset?.let { it.rig != snapshot() } ?: false

    /** Meter levels in dBFS (-60..0). */
    var inputLevelDb by mutableFloatStateOf(METER_FLOOR_DB)
        private set
    var outputLevelDb by mutableFloatStateOf(METER_FLOOR_DB)
        private set
    /** Share of the audio time budget in use (0..1+). Near 1 = crackles. */
    var cpuLoad by mutableFloatStateOf(0f)
        private set

    // Tuner
    var tunerReading by mutableStateOf<TunerReading?>(null)
        private set
    private var tunerJob: Job? = null

    private var meterJob: Job? = null

    init {
        NativeAudio.setBufferBursts(bufferBursts)
        NativeAudio.setInputCalibration(calibrate, interfaceDbu)
        NativeAudio.setEqBeforeCab(eqBeforeCab)
        NativeAudio.setSharedMode(sharedAudio)
        viewModelScope.launch { restoreLastSession() }
        viewModelScope.launch(Dispatchers.IO) { cleanDownloadCache() }
        listenToPedals()
    }

    // ---- Settings

    fun updateBufferBursts(bursts: Int) {
        bufferBursts = bursts
        settings.bufferBursts = bursts
        NativeAudio.setBufferBursts(bursts)
    }

    fun updateCalibration(enabled: Boolean = calibrate, dbu: Float = interfaceDbu) {
        calibrate = enabled
        interfaceDbu = dbu
        settings.calibrate = enabled
        settings.interfaceDbu = dbu
        NativeAudio.setInputCalibration(enabled, dbu)
    }

    fun updateSharedAudio(shared: Boolean) {
        sharedAudio = shared
        settings.sharedAudio = shared
        NativeAudio.setSharedMode(shared)
    }

    fun updateEqBeforeCab(before: Boolean) {
        eqBeforeCab = before
        settings.eqBeforeCab = before
        NativeAudio.setEqBeforeCab(before)
    }

    fun chooseDevices(input: DeviceChoice?, output: DeviceChoice?) {
        inputDevice = input
        outputDevice = output
        settings.inputDevice = input
        settings.outputDevice = output
        applyDevices()
    }

    /** Looks up the remembered devices (ids change when replugged) and tells the engine. */
    fun applyDevices() {
        val app = getApplication<Application>()
        NativeAudio.setDevices(Devices.resolve(app, inputDevice, inputs = true), Devices.resolve(app, outputDevice, inputs = false))
    }

    /** Old TONE3000 downloads: once loaded, tones live in the library, so the download cache can go. */
    private fun cleanDownloadCache() {
        File(getApplication<Application>().cacheDir, "t3k").listFiles()?.forEach { it.delete() }
        File(getApplication<Application>().cacheDir, "import").listFiles()?.forEach { it.delete() }
    }

    // ---- Audio on/off and controls

    fun toggleAudio() {
        if (running) {
            if (recordingSeconds != null) stopRecording()
            NativeAudio.stop()
            AudioService.stop(getApplication())
            running = false
            meterJob?.cancel()
            resetMeters()
        } else {
            applyDevices()
            running = NativeAudio.start()
            if (!running) message = NativeAudio.statusText()
            if (running) {
                AudioService.start(getApplication()) // keep playing in the background
                startMeters()
            }
        }
        status = NativeAudio.statusText()
    }

    fun setInputGain(db: Float) {
        inputGainDb = db
        NativeAudio.setInputGainDb(db)
    }

    fun setOutputGain(db: Float) {
        outputGainDb = db
        NativeAudio.setOutputGainDb(db)
    }

    fun setNormalizeEnabled(enabled: Boolean) {
        normalize = enabled
        NativeAudio.setNormalize(enabled)
    }

    fun toggleGate(enabled: Boolean) {
        gateEnabled = enabled
        pushGate()
    }

    fun setGateThreshold(db: Float) {
        gateThresholdDb = db
        pushGate()
    }

    fun toggleEq(enabled: Boolean) {
        eqEnabled = enabled
        pushEq()
    }

    fun setEqKnobs(bass: Float = this.bass, middle: Float = this.middle, treble: Float = this.treble) {
        this.bass = bass
        this.middle = middle
        this.treble = treble
        pushEq()
    }

    fun resetEq() = setEqKnobs(5f, 5f, 5f)

    private fun pushGate() = NativeAudio.setGate(gateEnabled, gateThresholdDb)

    private fun pushEq() = NativeAudio.setEq(eqEnabled, bass, middle, treble)

    fun dismissMessage() {
        message = null
    }

    // ---- Chain editing

    val canAddBlock: Boolean get() = blocks.size < MAX_BLOCKS

    /** The lane a block picked in the browser goes to ("+ Add to lane B"); null = the usual place. */
    var pendingLane: Lane? = null

    /** Adds an empty block. [lane] null = a sensible place (with a split: pedals before it, effects after a merge, the rest in lane A). */
    fun addBlock(kind: BlockKind, lane: Lane? = null): ChainBlock? {
        if (!canAddBlock) {
            message = "The chain is full ($MAX_BLOCKS blocks). Phones usually run out of power before that."
            return null
        }
        val target = lane ?: when {
            !routing.split -> Lane.MAIN
            kind == BlockKind.PEDAL -> Lane.MAIN
            routing.merged && (kind == BlockKind.OUTBOARD || kind == BlockKind.SPACE) -> Lane.AFTER
            else -> Lane.A
        }
        val block = ChainBlock(nextId++, kind).apply { this.lane = target }
        // The usual order: pedals -> amp -> cab -> outboard -> space. A new block goes right after
        // the last block of its lane that comes before it in that order (or at the start of its lane).
        val inLane = blocks.filter { it.lane == target }
        val after = inLane.lastOrNull { rank(it.kind) <= rank(kind) }
        val index = when {
            after != null -> blocks.indexOf(after) + 1
            inLane.isNotEmpty() -> blocks.indexOf(inLane.first())
            else -> blocks.indexOfLast { it.lane.ordinal <= target.ordinal } + 1
        }
        blocks.add(index, block)
        pushOrder()
        return block
    }

    /** For a tone picked from the Browse tab: an empty block of its kind, else the first of its kind. */
    private fun autoBlock(kind: BlockKind): ChainBlock? =
        blocks.firstOrNull { it.kind == kind && it.isEmpty } ?: blocks.firstOrNull { it.kind == kind }

    fun removeBlock(block: ChainBlock) {
        NativeAudio.removeBlock(block.id)
        blocks.remove(block)
        pushOrder()
    }

    /** Empties a block but keeps it in the chain. */
    fun clearBlock(block: ChainBlock) {
        NativeAudio.removeBlock(block.id)
        block.fileName = null
        block.file = null
        block.tone = null
        block.enabled = true
        block.levelDb = 0f
    }

    /** True when a lane isn't in the usual pedals -> amp -> cab -> outboard -> space order. */
    val chainOutOfOrder: Boolean
        get() = Lane.entries.any { lane -> blocks.filter { it.lane == lane }.zipWithNext().any { (a, b) -> rank(a.kind) > rank(b.kind) } }

    /** Puts each lane in the usual order (blocks of the same kind keep their order). */
    fun tidyOrder() {
        val sorted = blocks.sortedWith(compareBy<ChainBlock>({ it.lane.ordinal }, { rank(it.kind) }))
        blocks.clear()
        blocks.addAll(sorted)
        pushOrder()
    }

    private fun rank(kind: BlockKind): Int = when (kind) {
        BlockKind.PEDAL -> 0
        BlockKind.AMP, BlockKind.ANY -> 1
        BlockKind.CAB -> 2
        BlockKind.OUTBOARD -> 3
        BlockKind.SPACE -> 4
    }

    /** Moves a block one step up (-1) or down (+1) within its lane. */
    fun move(block: ChainBlock, delta: Int) {
        val lane = blocks.filter { it.lane == block.lane }
        val from = lane.indexOf(block)
        val other = lane.getOrNull(from + delta) ?: return
        val i = blocks.indexOf(block)
        val j = blocks.indexOf(other)
        blocks[i] = other
        blocks[j] = block
        pushOrder()
    }

    fun canMove(block: ChainBlock, delta: Int): Boolean {
        val lane = blocks.filter { it.lane == block.lane }
        return (lane.indexOf(block) + delta) in lane.indices
    }

    // ---- Branch and merge

    /**
     * Splits the chain after [block] (null = before the first block). The blocks after that
     * point go to lane A; lane B starts empty (a clean copy of the signal until you add blocks).
     */
    fun splitAfter(block: ChainBlock?) {
        if (routing.split) return
        val cut = if (block == null) 0 else blocks.indexOf(block) + 1
        blocks.forEachIndexed { i, b -> b.lane = if (i < cut) Lane.MAIN else Lane.A }
        routing = routing.copy(split = true, merged = false, panA = -1f, panB = 1f, balance = 0f)
        solo = 0
        pushOrder()
        pushMix()
    }

    /** Joins the lanes into one mix; blocks added after this point are shared by both lanes. */
    fun mergeLanes() {
        if (!routing.split || routing.merged) return
        routing = routing.copy(merged = true, panA = 0f, panB = 0f)
        pushOrder()
        pushMix()
    }

    /** Back to separate lanes: blocks after the merge move to the end of lane A. */
    fun unmergeLanes() {
        if (!routing.merged) return
        blocks.filter { it.lane == Lane.AFTER }.forEach { it.lane = Lane.A }
        routing = routing.copy(merged = false, panA = -1f, panB = 1f)
        pushOrder()
        pushMix()
    }

    /** Back to one line: lane B's blocks are removed, everything else stays in order. */
    fun joinLanes() {
        blocks.filter { it.lane == Lane.B }.forEach { removeBlockQuietly(it) }
        blocks.forEach { it.lane = Lane.MAIN }
        routing = Routing(monoOut = false)
        solo = 0
        pushOrder()
        pushMix()
    }

    /** Puts a block in another lane (at the end of it). */
    fun setLane(block: ChainBlock, lane: Lane) {
        val allowed = when (lane) {
            Lane.MAIN -> true
            Lane.A, Lane.B -> routing.split
            Lane.AFTER -> routing.merged
        }
        if (!allowed || block.lane == lane) return
        blocks.remove(block)
        block.lane = lane
        blocks.add(blocks.indexOfLast { it.lane.ordinal <= lane.ordinal } + 1, block)
        pushOrder()
    }

    fun setLaneMix(
        balance: Float = routing.balance,
        panA: Float = routing.panA,
        panB: Float = routing.panB,
        flipB: Boolean = routing.flipB,
        monoOut: Boolean = routing.monoOut,
    ) {
        routing = routing.copy(balance = balance, panA = panA, panB = panB, flipB = flipB, monoOut = monoOut)
        pushMix()
    }

    fun setSoloLane(lane: Int) {
        solo = lane
        pushMix()
    }

    private fun pushMix() = with(routing) { NativeAudio.setLaneMix(balance, panA, panB, flipB, solo, monoOut) }

    private fun removeBlockQuietly(block: ChainBlock) {
        NativeAudio.removeBlock(block.id)
        blocks.remove(block)
    }

    fun setBlockLevel(block: ChainBlock, db: Float) {
        block.levelDb = db
        NativeAudio.setBlockLevelDb(block.id, db)
    }

    fun setEnabled(block: ChainBlock, enabled: Boolean) {
        block.enabled = enabled
        NativeAudio.setBlockEnabled(block.id, enabled)
    }

    /** Tells the engine the order and lanes. Keeps the list grouped: main, lane A, lane B, after the merge. */
    private fun pushOrder() {
        if (!routing.split) blocks.forEach { it.lane = Lane.MAIN }
        if (!routing.merged) blocks.filter { it.lane == Lane.AFTER }.forEach { it.lane = Lane.A }
        val grouped = blocks.sortedBy { it.lane.ordinal } // stable: keeps the order inside each lane
        if (grouped != blocks.toList()) {
            blocks.clear()
            blocks.addAll(grouped)
        }
        NativeAudio.setRouting(blocks.map { it.id }.toLongArray(), blocks.map { it.lane.engineCode }.toIntArray(), routing.split)
    }

    /**
     * Loads a file that's already on disk (e.g. downloaded from TONE3000) into block [blockId].
     * A copy goes into the tone library so presets keep working offline.
     * If that block was removed meanwhile, a new block of [kind] is added. Returns an error or null.
     */
    suspend fun loadFile(blockId: Long, kind: BlockKind, file: File, tone: LoadedTone?, preferredName: String? = null): String? =
        rigLock.withLock {
            val block = blocks.firstOrNull { it.id == blockId }
                ?: (if (blockId == BlockTarget.AUTO.blockId) autoBlock(kind) else null) // Browse tab: a fitting block
                ?: addBlock(kind, pendingLane.takeIf { blockId != BlockTarget.AUTO.blockId }.also { pendingLane = null })
                ?: return@withLock message
            loadIntoBlock(block, file, tone, preferredName ?: file.name)
        }

    private suspend fun loadIntoBlock(block: ChainBlock, file: File, tone: LoadedTone?, preferredName: String): String? {
        block.loading = true
        try {
            val stored = withContext(Dispatchers.IO) {
                runCatching { store.importToLibrary(file, preferredName) }
            }.getOrElse { return it.message ?: "Could not save the file." }
            val error = withContext(Dispatchers.IO) { NativeAudio.loadBlock(block.id, stored.path) }
            if (error == null) {
                block.fileName = tone?.modelName ?: preferredName
                block.file = stored.name
                block.tone = tone
                NativeAudio.setBlockEnabled(block.id, block.enabled)
                NativeAudio.setBlockLevelDb(block.id, block.levelDb)
                pushOrder() // a newly loaded block goes where it sits in the list
            }
            return error
        } finally {
            block.loading = false
        }
    }

    // ---- "Add a cab" tip (TONE3000 shows the same advice for amp-head-only downloads)

    /** True after an amp-head-only capture was loaded into a chain with no cabinet IR. */
    var cabTip by mutableStateOf(false)
        private set

    /** Call after loading a tone whose gear is "amp" (head only, no speaker). */
    fun checkCabAfterAmpHead() {
        if (settings.cabTipOff) return
        val hasCab = blocks.any { it.enabled && it.file?.endsWith(".wav", ignoreCase = true) == true }
        if (!hasCab) cabTip = true
    }

    fun dismissCabTip(forever: Boolean) {
        cabTip = false
        if (forever) settings.cabTipOff = true
    }

    /** Copies a file picked on the phone into app storage (C++ needs a real path), then loads it. */
    fun loadFromPhone(block: ChainBlock, uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = displayName(uri)
                    val lower = name.lowercase()
                    if (!lower.endsWith(".nam") && !lower.endsWith(".wav")) {
                        return@runCatching null to "Please pick a .nam capture or a .wav IR (got \"$name\")."
                    }
                    val tmp = File(getApplication<Application>().cacheDir, "import/${name.replace('/', '_')}")
                    tmp.parentFile?.mkdirs()
                    getApplication<Application>().contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "Could not open the file." }
                        tmp.outputStream().use { input.copyTo(it) }
                    }
                    tmp to null
                }.getOrElse { null to (it.message ?: "Could not read the file.") }
            }
            val (file, error) = result
            if (file == null) {
                message = error
                return@launch
            }
            loadFile(block.id, block.kind, file, tone = null, preferredName = file.name)?.let { message = it }
            withContext(Dispatchers.IO) { file.delete() }
        }
    }

    private fun displayName(uri: Uri): String {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) return c.getString(0) }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    // ---- Tones saved on this phone (the library folder)

    /** A tone file kept on the phone, and what uses it. */
    data class StoredTone(val file: String, val label: String, val bytes: Long, val usedBy: List<String>)

    /** Every saved tone file, with which presets (or the current rig) use it. */
    suspend fun storedTones(): List<StoredTone> {
        val current = snapshot()
        val sources = listOf("Current rig" to current) + presets.map { it.name to it.rig }
        return withContext(Dispatchers.IO) {
            store.libraryDir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }.map { f ->
                val uses = sources.filter { (_, rig) -> rig.blocks.any { it.file == f.name } }.map { it.first }
                val named = sources.asSequence().flatMap { it.second.blocks.asSequence() }.firstOrNull { it.file == f.name }
                val label = named?.tone?.let { "${it.title} · ${it.modelName}" } ?: named?.fileName ?: f.name
                StoredTone(f.name, label, f.length(), uses)
            }.sortedBy { it.label.lowercase() }
        }
    }

    /** Deletes a saved tone that nothing uses (a tone in use must be removed from the rig/presets first). */
    fun deleteStoredTones(files: List<String>, onDone: () -> Unit) {
        val inUse = snapshot().files + presets.flatMap { it.rig.files }
        if (files.any { it in inUse }) {
            message = "That tone is still used by your rig or a preset. Remove it there first."
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { files.forEach { store.libraryFile(it).delete() } }
            onDone()
        }
    }

    // ---- Saving: current setup, presets

    /** The current sound as plain data. */
    fun snapshot(): RigState = RigState(
        blocks = blocks.map { SavedBlock(it.kind.name, it.enabled, it.levelDb, it.file, it.fileName, it.tone, it.lane) },
        inputGainDb = inputGainDb,
        outputGainDb = outputGainDb,
        normalize = normalize,
        gateEnabled = gateEnabled,
        gateThresholdDb = gateThresholdDb,
        eqEnabled = eqEnabled,
        bass = bass,
        middle = middle,
        treble = treble,
        routing = routing,
    )

    /**
     * Switches to [rig] without a gap: the new blocks load silently beside the chain that's
     * playing (like a stage crew setting up behind the curtain), then everything swaps at once.
     */
    private suspend fun applyRig(rig: RigState): Int = rigLock.withLock {
        val staged = mutableListOf<ChainBlock>()
        var missing = 0
        for (saved in rig.blocks.take(MAX_BLOCKS)) {
            val kind = runCatching { BlockKind.valueOf(saved.kind) }.getOrDefault(BlockKind.ANY)
            val block = ChainBlock(nextId++, kind).apply {
                enabled = saved.enabled
                levelDb = saved.levelDb
                lane = when {
                    !rig.routing.split -> Lane.MAIN
                    saved.lane == Lane.AFTER && !rig.routing.merged -> Lane.A
                    else -> saved.lane
                }
            }
            staged += block
            val name = saved.file ?: continue
            val file = store.libraryFile(name)
            val error = if (!file.exists()) "missing" else withContext(Dispatchers.IO) { NativeAudio.stageBlock(block.id, file.path) }
            if (error != null) {
                missing++
                continue
            }
            block.fileName = saved.tone?.modelName ?: saved.fileName ?: name
            block.file = name
            block.tone = saved.tone
            NativeAudio.setBlockEnabled(block.id, block.enabled)
            NativeAudio.setBlockLevelDb(block.id, block.levelDb)
        }
        // The swap: one step for the chain (and its lanes), then the knobs.
        staged.sortBy { it.lane.ordinal }
        routing = rig.routing
        solo = 0
        pushMix() // the lane mix first, so the new lanes start at the right balance
        NativeAudio.replaceChain(staged.map { it.id }.toLongArray(), staged.map { it.lane.engineCode }.toIntArray(), rig.routing.split)
        blocks.clear()
        blocks.addAll(staged)
        setInputGain(rig.inputGainDb)
        setOutputGain(rig.outputGainDb)
        setNormalizeEnabled(rig.normalize)
        gateEnabled = rig.gateEnabled
        gateThresholdDb = rig.gateThresholdDb
        pushGate()
        eqEnabled = rig.eqEnabled
        setEqKnobs(rig.bass, rig.middle, rig.treble)
        missing
    }

    private suspend fun restoreLastSession() {
        val (session, saved) = withContext(Dispatchers.IO) { store.loadSession() to store.loadPresets() }
        presets.addAll(saved)
        // Throw out tone copies that nothing uses anymore (only at startup, when nothing is loading).
        withContext(Dispatchers.IO) {
            val inUse = (session?.rig?.files ?: emptySet()) + saved.flatMap { it.rig.files }
            store.cleanLibrary(inUse)
        }
        if (session != null) {
            currentPresetId = session.currentPresetId?.takeIf { id -> presets.any { it.id == id } }
            val missing = applyRig(session.rig)
            if (missing > 0) message = "$missing tone file(s) from last time couldn't be loaded."
        } else {
            // First launch: an empty Amp -> Cab chain, like before.
            applyRig(RigState(blocks = listOf(SavedBlock(BlockKind.AMP.name), SavedBlock(BlockKind.CAB.name))))
        }
        restoring = false
        startAutosave()
    }

    /** Saves the current setup about a second after anything changes. */
    private fun startAutosave() {
        viewModelScope.launch {
            snapshotFlow { SavedSession(snapshot(), currentPresetId) }
                .drop(1)
                .debounce(800)
                .collect { session -> withContext(Dispatchers.IO) { store.saveSession(session) } }
        }
    }

    fun savePresetAs(name: String) {
        val preset = Preset(UUID.randomUUID().toString(), name.trim().ifBlank { "My preset" }, snapshot())
        presets += preset
        currentPresetId = preset.id
        persistPresets()
    }

    /** Overwrites the selected preset with the current sound. */
    fun updateCurrentPreset() {
        val index = presets.indexOfFirst { it.id == currentPresetId }
        if (index < 0) return
        presets[index] = presets[index].copy(rig = snapshot())
        persistPresets()
    }

    fun renamePreset(preset: Preset, name: String) {
        val index = presets.indexOfFirst { it.id == preset.id }
        if (index < 0 || name.isBlank()) return
        presets[index] = presets[index].copy(name = name.trim())
        persistPresets()
    }

    /** Writes every preset and its tone files to one ZIP the user chose. */
    fun exportPresets(uri: Uri) {
        val copy = presets.toList()
        viewModelScope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    val out = requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri)) { "Couldn't create the file." }
                    val files = out.use { com.bcova.namplayer.rig.PresetBackup.export(copy, store, it) }
                    "Backed up ${copy.size} preset(s) and $files tone file(s)."
                }.getOrElse { "Backup failed: ${it.message}" }
            }
        }
    }

    /** Adds the presets (and tone files) from a backup ZIP. Your own presets are kept. */
    fun importPresets(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri)) { "Couldn't open the file." }
                    input.use {
                        com.bcova.namplayer.rig.PresetBackup.import(
                            it, store, presets.map { p -> p.name }.toSet(), File(getApplication<Application>().cacheDir, "backup"),
                        )
                    }
                }
            }
            result.onSuccess { r ->
                presets += r.presets
                persistPresets()
                message = "Imported ${r.presets.size} preset(s)." +
                    if (r.missingFiles > 0) " ${r.missingFiles} tone file(s) weren't in the backup." else ""
            }.onFailure { message = "Import failed: ${it.message}" }
        }
    }

    fun deletePreset(preset: Preset) {
        presets.removeAll { it.id == preset.id }
        if (currentPresetId == preset.id) currentPresetId = null
        persistPresets()
    }

    fun loadPreset(preset: Preset) {
        viewModelScope.launch {
            currentPresetId = preset.id
            val missing = applyRig(preset.rig)
            if (missing > 0) message = "$missing tone file(s) in \"${preset.name}\" couldn't be loaded."
        }
    }

    private fun persistPresets() {
        val copy = presets.toList()
        viewModelScope.launch(Dispatchers.IO) { store.savePresets(copy) }
    }

    // ---- Recording

    fun toggleRecording() = if (recordingSeconds != null) stopRecording() else startRecording()

    fun startRecording() {
        if (!running) {
            message = "Start audio first, then record."
            return
        }
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH-mm-ss", java.util.Locale.US).format(java.util.Date())
        val file = File(getApplication<Application>().cacheDir, "rec/Ampfield $stamp.wav").apply { parentFile?.mkdirs() }
        NativeAudio.startRecording(file.path)?.let { message = it; return }
        pendingRecording = file
        recordingSeconds = 0.0
    }

    private var pendingRecording: File? = null

    fun stopRecording() {
        val file = pendingRecording ?: return
        pendingRecording = null
        val seconds = NativeAudio.stopRecording()
        recordingSeconds = null
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { Recordings.publish(getApplication(), file, seconds) } }
            saved.onSuccess { lastRecording = it }.onFailure { message = "Couldn't save the recording: ${it.message}" }
        }
    }

    fun dismissRecording() {
        lastRecording = null
    }

    // ---- Footswitch / MIDI

    private fun listenToPedals() {
        val pedals = PedalController.get(getApplication())
        viewModelScope.launch { pedals.actions.collect(::handlePedal) }
        viewModelScope.launch {
            // MIDI Program Change N -> preset N (in list order).
            pedals.programs.collect { n -> presets.getOrNull(n)?.let(::loadPreset) }
        }
    }

    private fun handlePedal(action: PedalAction) {
        when (action) {
            PedalAction.NEXT_PRESET -> stepPreset(+1)
            PedalAction.PREV_PRESET -> stepPreset(-1)
            PedalAction.RECORD -> toggleRecording()
            PedalAction.GATE -> toggleGate(!gateEnabled)
            PedalAction.TUNER, PedalAction.LOOPER, PedalAction.LOOPER_STOP, PedalAction.LOOPER_UNDO,
            PedalAction.METRONOME, PedalAction.TRACK, PedalAction.JAM_FILL, PedalAction.JAM_SECTION,
            -> Unit // handled by the screen (AppRoot) / PracticeViewModel
            else -> {
                val index = action.ordinal - PedalAction.BLOCK_1.ordinal
                blocks.getOrNull(index)?.takeIf { !it.isEmpty }?.let { setEnabled(it, !it.enabled) }
            }
        }
    }

    fun stepPreset(delta: Int) {
        if (presets.isEmpty()) return
        val current = presets.indexOfFirst { it.id == currentPresetId }
        val next = if (current < 0) (if (delta > 0) 0 else presets.lastIndex)
        else ((current + delta) % presets.size + presets.size) % presets.size
        loadPreset(presets[next])
    }

    // ---- Tuner

    /** Starts tuning: output goes silent, and the reading updates ~20 times a second. */
    fun startTuner() {
        if (!running) toggleAudio()
        NativeAudio.setTunerActive(true)
        tunerJob?.cancel()
        tunerJob = viewModelScope.launch {
            var lastHeard = 0L
            while (isActive) {
                val r = withContext(Dispatchers.Default) { NativeAudio.readTunerPitch() }
                val hz = r[0]
                if (hz > 0f && r[1] > 0.8f) {
                    tunerReading = noteFor(hz)
                    lastHeard = System.currentTimeMillis()
                } else if (System.currentTimeMillis() - lastHeard > 1500) {
                    tunerReading = null // let the display rest after the note fades
                }
                delay(50)
            }
        }
    }

    fun stopTuner() {
        tunerJob?.cancel()
        tunerJob = null
        tunerReading = null
        NativeAudio.setTunerActive(false)
    }

    // ---- Meters

    private fun startMeters() {
        meterJob?.cancel()
        meterJob = viewModelScope.launch {
            while (isActive) {
                inputLevelDb = smooth(inputLevelDb, toDb(NativeAudio.takeInputPeak()))
                outputLevelDb = smooth(outputLevelDb, toDb(NativeAudio.takeOutputPeak()))
                cpuLoad = smoothLinear(cpuLoad, NativeAudio.takeCpuLoad())
                recordingSeconds = NativeAudio.recordingSeconds().takeIf { it >= 0 }
                if (!NativeAudio.isRunning()) {
                    // Stopped by the system (device unplugged and couldn't restart), or from the notification.
                    running = false
                    status = NativeAudio.statusText()
                    if (status != "Stopped") message = status
                    if (recordingSeconds != null) stopRecording()
                    AudioService.stop(getApplication())
                    resetMeters()
                    break
                }
                status = NativeAudio.statusText()
                latencyMs = NativeAudio.roundTripLatencyMs()
                delay(50)
            }
        }
    }

    private fun resetMeters() {
        inputLevelDb = METER_FLOOR_DB
        outputLevelDb = METER_FLOOR_DB
        cpuLoad = 0f
    }

    override fun onCleared() {
        if (recordingSeconds != null) stopRecording()
        NativeAudio.setTunerActive(false)
        NativeAudio.stop()
        AudioService.stop(getApplication())
        super.onCleared()
    }

    companion object {
        const val MAX_BLOCKS = 8 // matches EngineCore::kMaxBlocks
        private const val METER_FLOOR_DB = -60f
        private fun toDb(peak: Float): Float = max(METER_FLOOR_DB, 20f * log10(max(peak, 1e-6f)))

        // Fast attack, slow release, like a real meter.
        private fun smooth(current: Float, target: Float): Float =
            if (target > current) target else current + (target - current) * 0.15f

        private fun smoothLinear(current: Float, target: Float): Float =
            if (target > current) target else current + (target - current) * 0.05f
    }
}
