package com.bcova.namplayer.t3k

/**
 * The kinds of blocks you can add to the signal chain. The kind decides which TONE3000 tones
 * are shown when browsing or searching for that block (gear types + format).
 * Any block can still load any .nam or .wav file.
 */
enum class BlockKind(
    val label: String,
    val hint: String,
    val gears: Set<String>,
    val format: String?,
) {
    PEDAL("Pedal", "Overdrive, fuzz, boost…", setOf("pedal"), Tone.FORMAT_NAM),
    AMP("Amp", "Amp head or full rig", setOf("amp", "amp-cab"), Tone.FORMAT_NAM),
    CAB("Cab", "Cabinet impulse response (skip for Amp + Cab tones)", emptySet(), Tone.FORMAT_IR),
    OUTBOARD("Outboard", "Preamps, compressors, studio gear", setOf("outboard"), Tone.FORMAT_NAM),
    SPACE("Space", "Rooms and reverbs", setOf("space"), null),
    ANY("Any", "Anything from TONE3000", emptySet(), null),
}

/** The chain block a tone is being chosen for. */
data class BlockTarget(val blockId: Long, val kind: BlockKind) {
    /** Browsing from the Browse tab: the tone goes into a fitting block, chosen when it's loaded. */
    val isAuto: Boolean get() = blockId == AUTO_ID

    /** "Add block": the block is only created once a tone is actually loaded. */
    val isNew: Boolean get() = blockId == NEW_ID

    companion object {
        private const val AUTO_ID = -1L
        private const val NEW_ID = -2L
        val AUTO = BlockTarget(AUTO_ID, BlockKind.ANY)

        fun newBlock(kind: BlockKind) = BlockTarget(NEW_ID, kind)

        /** The TONE3000 gear filter for a block kind (null = all gear). */
        fun gearFor(kind: BlockKind): String? = when (kind) {
            BlockKind.PEDAL -> "pedal"
            BlockKind.AMP -> "amp"
            BlockKind.CAB -> "cab"
            BlockKind.OUTBOARD -> "outboard"
            BlockKind.SPACE -> "space"
            BlockKind.ANY -> null
        }

        /** The kind of block a tone belongs in (amp, pedal, cab…). */
        fun kindFor(tone: Tone): BlockKind = when {
            tone.gear == "space" -> BlockKind.SPACE
            tone.format == Tone.FORMAT_IR -> BlockKind.CAB
            tone.gear == "pedal" -> BlockKind.PEDAL
            tone.gear == "outboard" -> BlockKind.OUTBOARD
            tone.gear == "amp" || tone.gear == "amp-cab" || tone.gear == "full-rig" -> BlockKind.AMP
            tone.gear == "cab" -> BlockKind.CAB
            else -> BlockKind.ANY
        }
    }
}
