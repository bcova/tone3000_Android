package com.bcova.namplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Board = Color(0xFF16181C)
private val Display = Color(0xFF06120E)
private val DisplayText = Color(0xFF8BF5C6)
private val DisplayDim = Color(0xFF5FD9A6)
private val TileInk = Color(0xFF0E0F11)

/**
 * Live tab: the chain as a pedalboard of big stompbox tiles (tap to switch), the preset on a
 * "scribble strip" display with big previous/next, plus tuner and record.
 */
@Composable
fun LiveScreen(vm: AmpViewModel, onTuner: () -> Unit) {
    val preset = vm.currentPreset
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Preset display
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BoardButton("‹", "Previous preset", Modifier.size(56.dp, 76.dp)) { vm.stepPreset(-1) }
            Column(
                Modifier.weight(1f).height(76.dp).clip(RoundedCornerShape(12.dp)).background(Display)
                    .border(2.dp, Color(0xFF1F3A30), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    buildString {
                        append(if (preset == null) "NO PRESET" else "PRESET %02d".format(vm.presets.indexOf(preset) + 1))
                        if (vm.running) append(" · CPU ${(vm.cpuLoad * 100).toInt()}%")
                        if (vm.running && vm.latencyMs > 0) append(" · ${vm.latencyMs} MS")
                        if (!vm.running) append(" · AUDIO OFF")
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = if (vm.running) DisplayDim else Studio.Danger,
                )
                Text(
                    (preset?.name ?: "Save presets on the Rig tab").uppercase(),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = DisplayText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BoardButton("›", "Next preset", Modifier.size(56.dp, 76.dp)) { vm.stepPreset(+1) }
        }

        // The board: one stompbox per loaded block
        val loaded = vm.blocks.filter { !it.isEmpty }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Board).padding(12.dp)) {
            if (loaded.isEmpty()) {
                Text(
                    "Load tones on the Rig tab and they'll show up here as pedals.",
                    color = Studio.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            } else {
                LazyVerticalGrid(
                    GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(loaded, key = { it.id }) { block -> Stompbox(block) { vm.setEnabled(block, !block.enabled) } }
                }
            }
        }

        // Presets as quick buttons
        if (vm.presets.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.presets.take(4).forEachIndexed { i, p ->
                    val on = p.id == preset?.id
                    Box(
                        Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) Studio.Amber else Studio.Panel)
                            .border(1.dp, if (on) Studio.Amber else Studio.Line, RoundedCornerShape(12.dp))
                            .clickable(onClickLabel = "Load preset ${p.name}") { vm.loadPreset(p) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${i + 1}",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = if (on) Studio.Ground else Studio.Ink,
                        )
                    }
                }
            }
        }

        // Tuner / record / audio
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BoardButton("Tuner", "Open tuner", Modifier.weight(1f).height(64.dp), onClick = onTuner)
            val rec = vm.recordingSeconds
            BoardButton(
                if (rec != null) "● ${formatTime(rec)}" else "● Rec",
                if (rec != null) "Stop recording" else "Start recording",
                Modifier.weight(1f).height(64.dp),
                fill = if (rec != null) Studio.Danger else Color(0xFF262A31),
                onClick = vm::toggleRecording,
            )
            BoardButton(
                if (vm.running) "Stop" else "Start",
                if (vm.running) "Stop audio" else "Start audio",
                Modifier.weight(1f).height(64.dp),
                fill = if (vm.running) Color(0xFF262A31) else Studio.Amber,
                textColor = if (vm.running) Studio.Ink else Studio.Ground,
                onClick = vm::toggleAudio,
            )
        }
    }
}

/** A stompbox tile: colored by kind, LED lit when on, big footswitch. The whole tile toggles. */
@Composable
private fun Stompbox(block: ChainBlock, onToggle: () -> Unit) {
    val k = kindStyle(block.kind)
    val fill = if (block.enabled) k.pedal else Color(0xFF8E9BAA)
    Column(
        Modifier
            .shadow(4.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(fill)
            .clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                contentDescription = "${block.kind.label}: ${block.tone?.title ?: block.fileName}"
                stateDescription = if (block.enabled) "On" else "Off"
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                block.kind.label.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = TileInk.copy(alpha = 0.75f),
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(10.dp).clip(CircleShape)
                    .background(if (block.enabled) Color(0xFFFF3B30) else Color(0xFF3A0F0C)),
            )
        }
        Text(
            block.tone?.title ?: block.fileName ?: "",
            fontWeight = FontWeight.ExtraBold,
            fontSize = 15.sp,
            lineHeight = 18.sp,
            color = TileInk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.height(36.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) { Box(Modifier.size(14.dp).clip(CircleShape).background(TileInk)) }
        }
        Box(
            Modifier.align(Alignment.CenterHorizontally).size(48.dp).clip(CircleShape)
                .background(Color(0xFFD9DCE1)).border(3.dp, TileInk.copy(alpha = 0.55f), CircleShape),
        )
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun BoardButton(
    text: String,
    label: String,
    modifier: Modifier,
    fill: Color = Color(0xFF262A31),
    textColor: Color = Studio.Ink,
    onClick: () -> Unit,
) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(fill).clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontWeight = FontWeight.ExtraBold, fontSize = if (text.length <= 1) 30.sp else 17.sp, color = textColor, maxLines = 1)
    }
}

fun formatTime(seconds: Double): String {
    val s = seconds.toInt()
    return "%d:%02d".format(s / 60, s % 60)
}
