package com.bcova.namplayer.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.bcova.namplayer.rig.Recording
import com.bcova.namplayer.t3k.BlockKind
import com.bcova.namplayer.t3k.BlockTarget
import kotlin.math.abs
import kotlin.math.roundToInt

/** The Rig tab: preset, power and meters, the signal chain, and the knobs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RigScreen(vm: AmpViewModel, onBrowse: (BlockTarget) -> Unit, onTuner: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    var showPresets by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var sheetFor by remember { mutableStateOf<Long?>(null) }

    // Start audio: microphone permission first, then (Android 13+, once) the "now playing" notification.
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.toggleAudio() }
    fun startWithNotificationCheck() {
        val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !vm.settings.askedNotifications
        if (needsAsk) {
            vm.settings.askedNotifications = true
            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.toggleAudio()
        }
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startWithNotificationCheck()
    }
    fun power() {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            vm.running -> vm.toggleAudio()
            hasMic -> startWithNotificationCheck()
            else -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Phone file picker for a block. .nam has no standard file type, so any file; checked after.
    var pickingFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val block = vm.blocks.firstOrNull { it.id == pickingFor }
        if (uri != null && block != null) vm.loadFromPhone(block, uri)
        pickingFor = null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // ---- Header
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ampfield", fontFamily = GroteskFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.weight(1f))
            val rec = vm.recordingSeconds
            IconButton(onClick = vm::toggleRecording) {
                Box(Modifier.size(20.dp).border(2.dp, if (rec != null) Studio.Danger else Studio.Ink, CircleShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (rec != null) Studio.Danger else Studio.Ink))
                }
            }
            IconButton(onClick = onTuner) { TunerGlyph(Studio.Ink) }
            IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
        }

        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // ---- Preset
            val preset = vm.currentPreset
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(Studio.Panel)
                    .border(1.dp, Studio.Line, MaterialTheme.shapes.large).clickable { showPresets = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (preset == null) "NO PRESET" else "PRESET ${vm.presets.indexOf(preset) + 1}${if (vm.presetModified) " · EDITED" else ""}",
                        style = SectionLabel,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            preset?.name ?: "Presets",
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (vm.presetModified) Text("  •", color = Studio.Amber, style = MaterialTheme.typography.headlineSmall)
                    }
                }
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Open presets", tint = Studio.Muted)
            }

            // ---- Power + meters
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape)
                        .background(if (vm.running) Studio.Amber else Studio.Panel)
                        .border(1.dp, if (vm.running) Studio.Amber else Studio.Line, CircleShape)
                        .clickable(onClickLabel = if (vm.running) "Stop audio" else "Start audio") { power() },
                    contentAlignment = Alignment.Center,
                ) { PowerGlyph(if (vm.running) Studio.Ground else Studio.Ink) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LevelBar("IN", vm.inputLevelDb)
                    LevelBar("OUT", vm.outputLevelDb)
                    Text(
                        if (vm.running) {
                            "Playing · CPU ${(vm.cpuLoad * 100).roundToInt()}%" + (if (vm.latencyMs > 0) " · ${vm.latencyMs} ms" else "")
                        } else {
                            "Stopped · tap the power button to play"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (vm.running && vm.cpuLoad > 0.85f) Studio.Danger else Studio.Muted,
                    )
                }
            }

            vm.recordingSeconds?.let { Text("● Recording ${formatTime(it)}", color = Studio.Danger, style = MaterialTheme.typography.labelLarge) }
            vm.lastRecording?.let { RecordingBanner(it, vm::dismissRecording) }
            if (vm.restoring) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("  Loading your last setup…", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
                }
            }

            // ---- Chain
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SIGNAL CHAIN", style = SectionLabel, modifier = Modifier.weight(1f))
                if (vm.chainOutOfOrder) TextButton(onClick = vm::tidyOrder) { Text("Tidy order", color = Studio.Muted) }
                if (vm.canAddBlock) TextButton(onClick = { showAdd = true }) { Text("+ Add block", color = Studio.Amber) }
            }
            // Hold a block and drag it up or down to reorder the chain.
            val haptics = LocalHapticFeedback.current
            var dragId by remember { mutableStateOf<Long?>(null) }
            var dragOffset by remember { mutableFloatStateOf(0f) }
            var rowStep by remember { mutableFloatStateOf(1f) }
            val gapPx = with(LocalDensity.current) { 8.dp.toPx() }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.blocks.forEach { block ->
                    key(block.id) {
                        val dragging = dragId == block.id
                        ChainRow(
                            block,
                            dragging = dragging,
                            onOpen = { if (block.isEmpty) onBrowse(BlockTarget(block.id, block.kind)) else sheetFor = block.id },
                            onToggle = { vm.setEnabled(block, it) },
                            onRemove = { vm.removeBlock(block) },
                            modifier = Modifier
                                .onSizeChanged { rowStep = it.height + gapPx }
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                                .pointerInput(block.id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            dragId = block.id
                                            dragOffset = 0f
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            val index = vm.blocks.indexOf(block)
                                            if (dragOffset > rowStep / 2 && index < vm.blocks.lastIndex) {
                                                vm.move(block, 1); dragOffset -= rowStep
                                            } else if (dragOffset < -rowStep / 2 && index > 0) {
                                                vm.move(block, -1); dragOffset += rowStep
                                            }
                                        },
                                        onDragEnd = { dragId = null; dragOffset = 0f },
                                        onDragCancel = { dragId = null; dragOffset = 0f },
                                    )
                                },
                        )
                    }
                }
                if (vm.blocks.isEmpty()) Text("No blocks. Tap + Add block.", color = Studio.Muted, style = MaterialTheme.typography.bodyMedium)
                else Text("Hold a block and drag to reorder. Usual order: pedals → amp → cab → outboard → space.", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
            }

            // ---- Knobs: tone (EQ) on top, levels below. Every knob has the same text slots so they line up.
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(Studio.Panel)
                    .border(1.dp, Studio.Line, MaterialTheme.shapes.large).padding(vertical = 10.dp, horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                KnobGroupHeader("Tone") { TextButton(onClick = vm::resetEq) { Text("Reset EQ") } }
                Row(Modifier.fillMaxWidth()) {
                    EqKnob("Bass", vm.bass, vm.eqEnabled, Modifier.weight(1f)) { vm.setEqKnobs(bass = it) }
                    EqKnob("Middle", vm.middle, vm.eqEnabled, Modifier.weight(1f)) { vm.setEqKnobs(middle = it) }
                    EqKnob("Treble", vm.treble, vm.eqEnabled, Modifier.weight(1f)) { vm.setEqKnobs(treble = it) }
                }
                HorizontalDivider(color = Studio.Line, modifier = Modifier.padding(horizontal = 8.dp))
                KnobGroupHeader("Levels")
                Row(Modifier.fillMaxWidth()) {
                    Knob(
                        "Gate",
                        if (vm.gateEnabled) vm.gateThresholdDb else -100f,
                        -100f..0f,
                        if (vm.gateEnabled) "${vm.gateThresholdDb.roundToInt()} dB" else "Off",
                        onChange = { v ->
                            if (v <= -99f) vm.toggleGate(false)
                            else { vm.setGateThreshold(v.roundToInt().toFloat()); if (!vm.gateEnabled) vm.toggleGate(true) }
                        },
                        modifier = Modifier.weight(1f),
                        detailText = if (vm.gateEnabled) "threshold" else "",
                        defaultValue = -100f, // off
                    )
                    Knob(
                        "Input", vm.inputGainDb, -20f..20f, signedDb(vm.inputGainDb), { vm.setInputGain(it.roundToInt().toFloat()) },
                        Modifier.weight(1f), detailText = "into the chain", defaultValue = 0f,
                    )
                    Knob(
                        "Volume", vm.outputGainDb, -40f..12f, signedDb(vm.outputGainDb), { vm.setOutputGain(it.roundToInt().toFloat()) },
                        Modifier.weight(1f), detailText = "output", defaultValue = -6f,
                    )
                }
                HorizontalDivider(color = Studio.Line, modifier = Modifier.padding(horizontal = 8.dp))
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Match capture loudness", style = MaterialTheme.typography.bodyMedium)
                        Text("Keeps different tones at a similar volume", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
                    }
                    StudioSwitch(vm.normalize, vm::setNormalizeEnabled, "Match capture loudness")
                }
                Text(
                    "Drag a knob up or down to turn it. Double-tap a knob to reset it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Studio.Muted,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            Text(
                "Use a USB audio interface and headphones. The phone's speaker and mic will feed back.",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
            )
        }
    }

    if (showPresets) PresetsSheet(vm, onDismiss = { showPresets = false })
    if (showAdd) {
        AddBlockSheet(
            onDismiss = { showAdd = false },
            // The block is only added once a tone is loaded, so backing out leaves no empty block.
            onPick = { kind -> showAdd = false; onBrowse(BlockTarget.newBlock(kind)) },
            onPickFile = { kind ->
                showAdd = false
                vm.addBlock(kind)?.let { pickingFor = it.id; filePicker.launch(arrayOf("*/*")) }
            },
        )
    }
    sheetFor?.let { id ->
        val block = vm.blocks.firstOrNull { it.id == id }
        if (block == null) {
            sheetFor = null
        } else {
            val index = vm.blocks.indexOf(block)
            BlockSheet(
                block = block,
                canMoveUp = index > 0,
                canMoveDown = index < vm.blocks.lastIndex,
                onDismiss = { sheetFor = null },
                onBrowse = { sheetFor = null; onBrowse(BlockTarget(block.id, block.kind)) },
                onPhoneFile = { sheetFor = null; pickingFor = block.id; filePicker.launch(arrayOf("*/*")) },
                onLevel = { vm.setBlockLevel(block, it) },
                onMove = { vm.move(block, it) },
                onEmpty = { sheetFor = null; vm.clearBlock(block) },
                onRemove = { sheetFor = null; vm.removeBlock(block) },
            )
        }
    }
}

private fun signedDb(db: Float) = "${if (db > 0) "+" else ""}${db.roundToInt()} dB"

/** "TONE" / "LEVELS" label over a row of knobs, with an optional action on the right. */
@Composable
private fun KnobGroupHeader(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = Studio.Muted, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun EqKnob(label: String, value: Float, enabled: Boolean, modifier: Modifier, onChange: (Float) -> Unit) {
    // Same dB-per-step as the engine's tone stack (bass 4, middle 3, treble 2); 5 = flat.
    val perStep = when (label) { "Bass" -> 4f; "Middle" -> 3f; else -> 2f }
    val db = (value - 5f) * perStep
    Knob(
        label,
        value,
        0f..10f,
        "%.1f".format(value),
        onChange = { v -> onChange(if (abs(v - 5f) < 0.15f) 5f else (v * 10).roundToInt() / 10f) },
        modifier = modifier,
        enabled = enabled,
        detailText = if (value == 5f) "flat" else "%+.0f dB".format(db),
        defaultValue = 5f,
    )
}

/** One block in the chain: kind tile, what's loaded, on/off. Tap for its options. */
@Composable
private fun ChainRow(
    block: ChainBlock,
    dragging: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tone = block.tone
    Row(
        modifier.fillMaxWidth().shadow(if (dragging) 12.dp else 0.dp, MaterialTheme.shapes.medium)
            .clip(MaterialTheme.shapes.medium).background(if (dragging) Studio.PanelHigh else Studio.Panel)
            .border(1.dp, if (dragging) Studio.Amber else Studio.Line, MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box {
            if (tone?.imageUrl != null) ToneImage(tone.imageUrl, Modifier.size(44.dp), corner = 10.dp) else KindTile(block.kind)
        }
        Column(Modifier.weight(1f)) {
            Text(
                tone?.title ?: block.fileName ?: "Add ${block.kind.label.lowercase()}",
                style = MaterialTheme.typography.titleSmall,
                color = if (block.isEmpty) Studio.Muted else if (block.enabled) Studio.Ink else Studio.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    tone != null -> "${tone.gearLabel.ifEmpty { block.kind.label }} · ${tone.formatLabel} · @${tone.creator}"
                    !block.isEmpty -> "${block.kind.label} · from your phone"
                    else -> block.kind.hint
                } + if (!block.isEmpty && block.levelDb != 0f) " · ${signedDb(block.levelDb)}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            block.loading -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            block.isEmpty -> IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, contentDescription = "Remove empty ${block.kind.label} block", tint = Studio.Muted)
            }
            else -> StudioSwitch(block.enabled, onToggle, "${block.kind.label} on")
        }
    }
}

/** A block's options: browse, load from phone, level, move, empty, remove. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlockSheet(
    block: ChainBlock,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onDismiss: () -> Unit,
    onBrowse: () -> Unit,
    onPhoneFile: () -> Unit,
    onLevel: (Float) -> Unit,
    onMove: (Int) -> Unit,
    onEmpty: () -> Unit,
    onRemove: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Studio.PanelHigh) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KindTile(block.kind)
                Column(Modifier.weight(1f)) {
                    Text(block.kind.label.uppercase(), style = SectionLabel)
                    Text(block.tone?.title ?: block.fileName ?: "Empty", style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    block.tone?.let { Text("${it.modelName} · @${it.creator}", style = MaterialTheme.typography.bodySmall, color = Studio.Muted) }
                }
            }
            // TONE3000 design rule 1: the entry point sits where you add or change a block's tone.
            BrowseT3kButton(onClick = onBrowse, modifier = Modifier.fillMaxWidth(), fullLogo = true)
            OutlinedButton(onClick = onPhoneFile, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Load a file from your phone") }
            Column {
                Row {
                    Text("Level", modifier = Modifier.weight(1f))
                    Text(signedDb(block.levelDb), color = Studio.Muted)
                }
                Slider(
                    value = block.levelDb,
                    onValueChange = { v -> onLevel(if (abs(v) < 0.75f) 0f else v.roundToInt().toFloat()) },
                    valueRange = -24f..12f,
                )
                Text("How hard this block hits the next one, e.g. a boost into an amp.", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onMove(-1) }, enabled = canMoveUp, modifier = Modifier.weight(1f)) { Text("Move up") }
                OutlinedButton(onClick = { onMove(1) }, enabled = canMoveDown, modifier = Modifier.weight(1f)) { Text("Move down") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!block.isEmpty) OutlinedButton(onClick = onEmpty, modifier = Modifier.weight(1f)) { Text("Empty") }
                OutlinedButton(onClick = onRemove, modifier = Modifier.weight(1f)) { Text("Remove block", color = Studio.Danger) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddBlockSheet(onDismiss: () -> Unit, onPick: (BlockKind) -> Unit, onPickFile: (BlockKind) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Studio.PanelHigh) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("Add a block", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            BlockKind.entries.forEach { kind ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(kind) }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    KindTile(kind)
                    Column(Modifier.weight(1f)) {
                        Text(kind.label, style = MaterialTheme.typography.titleSmall)
                        Text(kind.hint, style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
                    }
                    TextButton(onClick = { onPickFile(kind) }) { Text("From phone", color = Studio.Muted) }
                }
            }
            Text(
                "Each capture uses phone power. Watch the CPU number: near 100% the sound will crackle.",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
    }
}

/** "Saved to Music/Ampfield" with a Share button. */
@Composable
private fun RecordingBanner(recording: Recording, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Studio.PanelHigh).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text("Recording saved (${formatTime(recording.seconds)})", style = MaterialTheme.typography.titleSmall)
            Text("${recording.location}/${recording.name}", style = MaterialTheme.typography.bodySmall, color = Studio.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        recording.uri?.let { uri ->
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, "Share recording"))
            }) { Text("Share") }
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Dismiss") }
    }
}

/** A thin level bar (dBFS -60..0); green, amber near the top, red when clipping. */
@Composable
private fun LevelBar(label: String, db: Float) {
    val fraction = ((db + 60f) / 60f).coerceIn(0f, 1f)
    val color = when {
        db > -3f -> Studio.Danger
        db > -12f -> Studio.Amber
        else -> Studio.Green
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = SectionLabel, modifier = Modifier.width(30.dp))
        Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Studio.Line)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color))
        }
    }
}

/** Tuning-fork-ish tuner icon. */
@Composable
fun TunerGlyph(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val s = size.width
        val stroke = Stroke(1.8.dp.toPx())
        drawLine(color, Offset(s / 2, s * 0.15f), Offset(s / 2, s * 0.55f), strokeWidth = stroke.width)
        drawCircle(color, s * 0.13f, Offset(s / 2, s * 0.67f), style = stroke)
        drawArc(color, 200f, 140f, false, Offset(s * 0.12f, s * 0.5f), androidx.compose.ui.geometry.Size(s * 0.76f, s * 0.76f), style = stroke)
    }
}

@Composable
private fun PowerGlyph(color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val s = size.width
        val w = 2.4.dp.toPx()
        drawLine(color, Offset(s / 2, s * 0.12f), Offset(s / 2, s * 0.46f), strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawArc(
            color, -60f, 300f, false, Offset(s * 0.18f, s * 0.2f), androidx.compose.ui.geometry.Size(s * 0.64f, s * 0.64f),
            style = Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
    }
}
