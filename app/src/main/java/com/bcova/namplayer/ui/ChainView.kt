package com.bcova.namplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bcova.namplayer.rig.Lane
import kotlin.math.abs
import kotlin.math.roundToInt

/** Lane colors: A amber, B blue. */
internal fun laneColor(lane: Lane): Color = if (lane == Lane.B) Studio.Blue else Studio.Amber

internal fun laneName(lane: Lane, merged: Boolean): String = when (lane) {
    Lane.MAIN -> "Before the split"
    Lane.A -> if (merged) "Lane A" else "Lane A · left"
    Lane.B -> if (merged) "Lane B" else "Lane B · right"
    Lane.AFTER -> "After the merge"
}

/**
 * The signal chain, with branch and merge (like the TONE3000 plugin):
 *
 *   shared blocks -> split -> lane A / lane B -> merge -> shared blocks
 *
 * Tap a dot between blocks to split there. [onOpen] opens a block; [onAddToLane] adds a block to a lane.
 */
@Composable
fun ChainSection(
    vm: AmpViewModel,
    onOpen: (ChainBlock) -> Unit,
    onAddToLane: (Lane) -> Unit,
    onMix: () -> Unit,
) {
    val routing = vm.routing
    val main = vm.blocks.filter { it.lane == Lane.MAIN }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!routing.split) {
            // One line, with a split point between every two blocks (and before/after them).
            if (main.isNotEmpty()) SplitDot(onSplit = { vm.splitAfter(null) })
            BlockGroup(vm, main, onOpen, between = { block -> SplitDot(onSplit = { vm.splitAfter(block) }) })
            return@Column
        }
        BlockGroup(vm, main, onOpen)
        JunctionCard(
            title = "Split",
            detail = if (routing.merged) "Two lanes, mixed together below" else "Lane A left · lane B right",
            onClick = onMix,
        )
        for (lane in listOf(Lane.A, Lane.B)) {
            LaneBox(lane, routing.merged, vm.solo) {
                val inLane = vm.blocks.filter { it.lane == lane }
                BlockGroup(vm, inLane, onOpen)
                if (inLane.isEmpty()) {
                    Text(
                        "Empty: this lane plays your signal as it is at the split (dry).",
                        style = MaterialTheme.typography.bodySmall,
                        color = Studio.Muted,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                if (vm.canAddBlock) {
                    TextButton(onClick = { onAddToLane(lane) }) { Text("+ Add to lane ${lane.name}", color = laneColor(lane)) }
                }
            }
        }
        if (routing.merged) {
            JunctionCard(title = "Merge", detail = "Both lanes into the blocks below", onClick = onMix)
            val after = vm.blocks.filter { it.lane == Lane.AFTER }
            BlockGroup(vm, after, onOpen)
            if (after.isEmpty() && vm.canAddBlock) {
                TextButton(onClick = { onAddToLane(Lane.AFTER) }) { Text("+ Add after the merge (e.g. a shared cab or reverb)", color = Studio.Amber) }
            }
        } else {
            TextButton(onClick = vm::mergeLanes, modifier = Modifier.fillMaxWidth()) {
                Text("Merge lanes here", color = Studio.Muted)
            }
        }
    }
}

/** Blocks of one lane; hold and drag to reorder inside the lane. [between] draws after each block. */
@Composable
private fun BlockGroup(
    vm: AmpViewModel,
    group: List<ChainBlock>,
    onOpen: (ChainBlock) -> Unit,
    between: (@Composable (ChainBlock) -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    var dragId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowStep by remember { mutableFloatStateOf(1f) }
    val gapPx = with(LocalDensity.current) { 8.dp.toPx() }
    Column(verticalArrangement = Arrangement.spacedBy(if (between != null) 0.dp else 8.dp)) {
        group.forEach { block ->
            key(block.id) {
                val dragging = dragId == block.id
                Column(
                    Modifier
                        .onSizeChanged { rowStep = it.height + if (between != null) 0f else gapPx }
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f },
                ) {
                    ChainRow(
                        block,
                        dragging = dragging,
                        onOpen = { onOpen(block) },
                        onToggle = { vm.setEnabled(block, it) },
                        onRemove = { vm.removeBlock(block) },
                        modifier = Modifier.pointerInput(block.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    dragId = block.id
                                    dragOffset = 0f
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffset += amount.y
                                    if (dragOffset > rowStep / 2 && vm.canMove(block, 1)) {
                                        vm.move(block, 1); dragOffset -= rowStep
                                    } else if (dragOffset < -rowStep / 2 && vm.canMove(block, -1)) {
                                        vm.move(block, -1); dragOffset += rowStep
                                    }
                                },
                                onDragEnd = { dragId = null; dragOffset = 0f },
                                onDragCancel = { dragId = null; dragOffset = 0f },
                            )
                        },
                    )
                    between?.invoke(block)
                }
            }
        }
    }
}

/** A small dot on the cable between blocks. Tap it for "Split here". */
@Composable
private fun SplitDot(onSplit: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(Studio.Line))
        Box(
            Modifier.size(24.dp).clip(CircleShape).clickable(onClickLabel = "Split options") { menu = true }
                .semantics { contentDescription = "Split point" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(Studio.Muted))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Split here")
                        Text("Two lanes from this point, e.g. one amp into two cabs", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
                    }
                },
                onClick = { menu = false; onSplit() },
            )
        }
    }
}

/** The split or merge point: what it does, tap for the mix. */
@Composable
private fun JunctionCard(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Studio.AmberDeep)
            .border(1.dp, Studio.Amber.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
            .clickable(onClickLabel = "Open the lane mix", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title.uppercase(), style = SectionLabel, color = Studio.Amber)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Studio.Ink)
        }
        Text("Mix", color = Studio.Amber, style = MaterialTheme.typography.labelLarge)
    }
}

/** A lane: colored line down the left, its name, its blocks. */
@Composable
private fun LaneBox(lane: Lane, merged: Boolean, solo: Int, content: @Composable () -> Unit) {
    val color = laneColor(lane)
    val muted = (solo == 1 && lane == Lane.B) || (solo == 2 && lane == Lane.A)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 6.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(color.copy(alpha = if (muted) 0.3f else 1f)))
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 2.dp, bottom = 2.dp)) {
            Text(
                laneName(lane, merged).uppercase() + if (muted) " · MUTED (SOLO)" else "",
                style = SectionLabel,
                color = color,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            content()
        }
    }
}

/** The mix where the lanes meet: balance, pan, polarity, solo, mono, merge/unmerge, join. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaneMixSheet(vm: AmpViewModel, onDismiss: () -> Unit) {
    val r = vm.routing
    var confirmJoin by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Studio.PanelHigh) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Split & merge", style = MaterialTheme.typography.titleLarge)
            Text(
                if (r.merged) "Both lanes are mixed together, then go through the blocks after the merge."
                else "Lane A plays on the left, lane B on the right. Use headphones or a stereo interface to hear both.",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
            )

            MixSlider("Balance", r.balance, balanceText(r.balance)) { vm.setLaneMix(balance = it) }
            MixSlider("Pan · lane A", r.panA, panText(r.panA), Studio.Amber) { vm.setLaneMix(panA = it) }
            MixSlider("Pan · lane B", r.panB, panText(r.panB), Studio.Blue) { vm.setLaneMix(panB = it) }

            Column {
                Text("Solo", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Both" to 0, "Only A" to 1, "Only B" to 2).forEach { (label, value) ->
                        FilterChip(
                            selected = vm.solo == value,
                            onClick = { vm.setSoloLane(value) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Studio.AmberDeep, selectedLabelColor = Studio.Amber),
                        )
                    }
                }
                Text("To hear one lane while you set it up. Not saved in presets.", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
            }

            SwitchRow("Flip lane B polarity", "Try this if the two lanes sound thin or hollow together.", r.flipB) { vm.setLaneMix(flipB = it) }
            SwitchRow("Mono output", "The same sound in both ears. For a mono amp, a PA, or one earbud.", r.monoOut) { vm.setLaneMix(monoOut = it) }

            HorizontalDivider(color = Studio.Line)
            if (r.merged) {
                OutlinedButton(onClick = vm::unmergeLanes, modifier = Modifier.fillMaxWidth()) { Text("Unmerge (keep the lanes separate)") }
            } else {
                OutlinedButton(onClick = vm::mergeLanes, modifier = Modifier.fillMaxWidth()) { Text("Merge the lanes") }
            }
            OutlinedButton(
                onClick = { if (vm.blocks.any { it.lane == Lane.B }) confirmJoin = true else { vm.joinLanes(); onDismiss() } },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Remove the split", color = Studio.Danger) }
            Text(
                "Each lane uses its own phone power. Two amps cost about twice the CPU of one.",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
            )
        }
    }
    if (confirmJoin) {
        val count = vm.blocks.count { it.lane == Lane.B }
        AlertDialog(
            onDismissRequest = { confirmJoin = false },
            title = { Text("Remove the split?") },
            text = { Text("Lane B's $count block(s) will be removed. Lane A stays in the chain.") },
            confirmButton = { TextButton(onClick = { confirmJoin = false; vm.joinLanes(); onDismiss() }) { Text("Remove", color = Studio.Danger) } },
            dismissButton = { TextButton(onClick = { confirmJoin = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MixSlider(label: String, value: Float, valueText: String, color: Color = Studio.Ink, onChange: (Float) -> Unit) {
    Column {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
            Text(valueText, color = Studio.Muted, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = value,
            // Snaps to the middle and the ends, which is where you usually want them.
            onValueChange = { v -> onChange(if (abs(v) < 0.06f) 0f else (v * 20).roundToInt() / 20f) },
            valueRange = -1f..1f,
        )
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
        }
        StudioSwitch(checked, onChange, title)
    }
}

private fun balanceText(b: Float): String = when {
    b == 0f -> "Both full"
    b < 0f -> "B at ${((1 + b) * 100).roundToInt()}%"
    else -> "A at ${((1 - b) * 100).roundToInt()}%"
}

private fun panText(p: Float): String = when {
    p == 0f -> "Center"
    p <= -1f -> "Left"
    p >= 1f -> "Right"
    p < 0f -> "${(-p * 100).roundToInt()}% left"
    else -> "${(p * 100).roundToInt()}% right"
}

/** Lane picker for a block's options sheet (only shown while the chain is split). */
@Composable
fun LanePicker(block: ChainBlock, merged: Boolean, onPick: (Lane) -> Unit) {
    Column {
        Text("Lane", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val lanes = listOf(Lane.MAIN to "Before", Lane.A to "A", Lane.B to "B") + if (merged) listOf(Lane.AFTER to "After") else emptyList()
            lanes.forEach { (lane, label) ->
                FilterChip(
                    selected = block.lane == lane,
                    onClick = { onPick(lane) },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Studio.AmberDeep,
                        selectedLabelColor = if (lane == Lane.B) Studio.Blue else Studio.Amber,
                    ),
                )
            }
        }
        Text("Before the split, lane A or B, or after the merge.", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
    }
}
