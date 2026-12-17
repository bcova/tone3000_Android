package com.bcova.namplayer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bcova.namplayer.rig.noteFor
import com.bcova.namplayer.trainer.Exercise
import com.bcova.namplayer.trainer.Exercises
import com.bcova.namplayer.trainer.Guitar
import com.bcova.namplayer.trainer.TrainerPath
import com.bcova.namplayer.trainer.Verdict
import com.bcova.namplayer.trainer.semitonesFrom
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private val HitGreen = Studio.Green
private val MissRed = Studio.Danger

// ============================================================================================
// Home (inside the Practice tab)
// ============================================================================================

/** The trainer's home: today's session, setup, and every exercise by path. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainerHome(vm: TrainerViewModel, practice: PracticeViewModel) {
    var picked by remember { mutableStateOf<Exercise?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Streak + today
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Today's session", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (vm.playedToday == 0) "A warm-up, a scale and a riff. About 10 minutes."
                    else "${vm.playedToday} played today. Keep going or call it a day.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Studio.Muted,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${vm.streak.days}", fontFamily = GroteskFamily, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = if (vm.streak.days > 0) Studio.Amber else Studio.Muted)
                Text(if (vm.streak.days == 1) "day streak" else "day streak", style = MaterialTheme.typography.labelSmall, color = Studio.Muted)
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel)) {
            vm.today.forEachIndexed { i, ex ->
                ExerciseRow(ex, vm, step = i + 1) { picked = ex }
            }
        }

        // Setup
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel)
                .clickable(onClick = vm::openSetup).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Setup check", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    if (vm.latencyMs != null) "Input, tuning and timing. Delay measured: ${vm.latencyMs!!.roundToInt()} ms"
                    else "Input, tuning and timing. Do this once with your real headphones.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Studio.Muted,
                )
            }
            Text("Open", color = Studio.Amber, style = MaterialTheme.typography.labelLarge)
        }

        TrainerPath.entries.forEach { path ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(path.label.uppercase(), style = MaterialTheme.typography.labelMedium, color = Studio.Muted)
                Text(path.blurb, style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel)) {
                    Exercises.inPath(path).forEach { ex -> ExerciseRow(ex, vm) { picked = ex } }
                }
            }
        }
        Text(
            "Every exercise is an original drill or riff. The trainer listens to your clean guitar, before the amp, so any tone works.",
            style = MaterialTheme.typography.bodySmall,
            color = Studio.Muted,
        )
    }

    picked?.let { ex ->
        ModalBottomSheet(onDismissRequest = { picked = null }, containerColor = Studio.PanelHigh) {
            ExerciseSheet(ex, vm, practice) { mode ->
                picked = null
                vm.open(ex, mode)
            }
        }
    }
}

@Composable
private fun ExerciseRow(ex: Exercise, vm: TrainerViewModel, step: Int? = null, onClick: () -> Unit) {
    val best = vm.best(ex.id)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (step != null) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(Studio.AmberDeep), contentAlignment = Alignment.Center) {
                Text("$step", color = Studio.Amber, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(ex.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (step != null) "${ex.path.label} · " else "") + ex.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            LevelDots(ex.level)
            Text(
                if (best.plays == 0) "New" else "Best ${best.accuracy}%",
                style = MaterialTheme.typography.labelSmall,
                color = if (best.accuracy >= 90) HitGreen else Studio.Muted,
            )
        }
    }
}

@Composable
private fun LevelDots(level: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.padding(bottom = 4.dp).semantics { contentDescription = "Level $level of 3" },
    ) {
        repeat(3) { i ->
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (i < level) Studio.Amber else Studio.Line))
        }
    }
}

@Composable
private fun ExerciseSheet(ex: Exercise, vm: TrainerViewModel, practice: PracticeViewModel, onPick: (TrainerMode) -> Unit) {
    val catalog = practice.catalog
    val best = vm.best(ex.id)
    val backing = if (ex.groove == 0) "Click only"
    else "${catalog.groove(ex.groove).name} in ${catalog.keys.getOrElse(ex.key) { "" }}, ${catalog.effectiveProgression(ex.progression, ex.groove).name.lowercase()}"
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(ex.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(ex.subtitle, color = Studio.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("${ex.bpm} BPM")
            Chip("${ex.bars} bars")
            Chip("${ex.notes.size} notes")
            if (best.plays > 0) Chip("Best ${best.accuracy}%", color = Studio.GreenDeep, textColor = HitGreen)
        }
        Text("Backing: $backing", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
        if (ex.tip.isNotEmpty()) Text(ex.tip, style = MaterialTheme.typography.bodyMedium)
        TrainerMode.entries.forEach { mode ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (mode == TrainerMode.LANE) Studio.AmberDeep else Studio.Panel)
                    .border(1.dp, if (mode == TrainerMode.LANE) Studio.Amber else Studio.Line, RoundedCornerShape(12.dp))
                    .clickable { onPick(mode) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(mode.label, fontWeight = FontWeight.SemiBold, color = if (mode == TrainerMode.LANE) Studio.Amber else Studio.Ink)
                Text(mode.blurb, style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
            }
        }
    }
}

// ============================================================================================
// Full-screen pages: setup, play, results
// ============================================================================================

@Composable
fun TrainerHost(vm: TrainerViewModel, amp: AmpViewModel, practice: PracticeViewModel) {
    BackHandler(enabled = vm.page != TrainerPage.HOME) { vm.back() }
    val stopOtherJam = { if (practice.rhythmOn) practice.toggleRhythm() }
    when (vm.page) {
        TrainerPage.SETUP -> SetupPage(vm, amp, stopOtherJam)
        TrainerPage.PLAY -> if (vm.mode == TrainerMode.LANE) LanePage(vm, amp, stopOtherJam) else WaitPage(vm, amp, stopOtherJam)
        TrainerPage.RESULTS -> ResultsPage(vm)
        TrainerPage.HOME -> Unit
    }
}

@Composable
private fun PageHeader(title: String, subtitle: String? = null, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Studio.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun AudioOffBanner(amp: AmpViewModel) {
    if (amp.running) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Audio is off. The trainer needs to hear your guitar.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Button(onClick = amp::toggleAudio) { Text("Start audio") }
    }
}

// ---- Setup

@Composable
private fun SetupPage(vm: TrainerViewModel, amp: AmpViewModel, stopOtherJam: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageHeader("Setup check", "Do this once with the headphones you practice with", onBack = vm::back)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AudioOffBanner(amp)
            SetupCard("1", "Input level", "Pick a string firmly. The bar should jump past the yellow line; soft picks too.") {
                LevelMeter(vm.levelDb, vm.thresholdDb)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sensitivity", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(84.dp))
                    // Left = only hard picks count; right = soft picks count too.
                    Slider(
                        value = -vm.thresholdDb,
                        onValueChange = { vm.updateThreshold(-it) },
                        valueRange = 25f..70f,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "Pick sensitivity" },
                    )
                }
            }
            SetupCard("2", "Tuning", "Play each open string. Off by more than a few cents? Tune up with the tuner on the Rig tab first.") {
                val hz = vm.pitchHz
                if (hz > 0) {
                    val r = noteFor(hz.toFloat())
                    val ok = abs(r.cents) <= 8
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(r.note, fontFamily = GroteskFamily, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = if (ok) HitGreen else Studio.Amber)
                        Text(
                            "  ${if (r.cents >= 0) "+" else ""}${r.cents.roundToInt()} cents ${if (ok) "· in tune" else if (r.cents > 0) "· sharp" else "· flat"}",
                            color = Studio.Muted,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                } else {
                    Text("Listening…", color = Studio.Muted, fontSize = 20.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            SetupCard(
                "3", "Timing",
                "Every phone and interface adds a little delay. Mute the strings with your fretting hand and pick once on every click: 2 to settle in, then ${com.bcova.namplayer.trainer.Calibration.CLICKS} that count.",
            ) {
                val beat = vm.calibrationBeat
                if (beat >= 0) {
                    Text(
                        if (beat <= 2) "Get ready… $beat" else "Click ${beat - 2} of ${com.bcova.namplayer.trainer.Calibration.CLICKS}",
                        fontFamily = GroteskFamily,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = Studio.Amber,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    OutlinedButton(onClick = vm::stopCalibration) { Text("Cancel") }
                } else {
                    Text(
                        vm.latencyMs?.let { "Measured delay: ${it.roundToInt()} ms" }
                            ?: "Not measured yet. Until then the phone's own estimate is used.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { stopOtherJam(); vm.startCalibration() }, enabled = amp.running) {
                            Text(if (vm.latencyMs == null) "Measure" else "Measure again")
                        }
                        if (vm.latencyMs != null) TextButton(onClick = vm::resetCalibration) { Text("Reset") }
                    }
                }
                vm.calibrationMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Studio.Muted) }
            }
            SetupCard("4", "Band volume", "How loud the backing band and click play under your guitar.") {
                Slider(
                    value = vm.backingVolume,
                    onValueChange = vm::updateBackingVolume,
                    modifier = Modifier.semantics { contentDescription = "Band volume" },
                )
            }
            Text(
                "Use wired headphones or your audio interface. Bluetooth headphones add about 200 ms of delay, which makes timing feel (and score) wrong.",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
            )
        }
        Button(
            onClick = vm::finishSetup,
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp),
        ) { Text(if (vm.exercise != null) "Done — start practicing" else "Done") }
    }
}

@Composable
private fun SetupCard(step: String, title: String, body: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(Studio.AmberDeep), contentAlignment = Alignment.Center) {
                Text(step, color = Studio.Amber, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        Text(body, style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
        content()
    }
}

/** Input level, -70…0 dB, with the pick threshold marked. */
@Composable
private fun LevelMeter(levelDb: Float, thresholdDb: Float) {
    val lo = -70f
    val frac = ((levelDb - lo) / -lo).coerceIn(0f, 1f)
    val mark = ((thresholdDb - lo) / -lo).coerceIn(0f, 1f)
    Canvas(
        Modifier.fillMaxWidth().height(14.dp).semantics { contentDescription = "Input level ${levelDb.roundToInt()} dB" },
    ) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Studio.Line, cornerRadius = r)
        drawRoundRect(if (levelDb > thresholdDb) HitGreen else Studio.Muted, size = Size(size.width * frac, size.height), cornerRadius = r)
        drawLine(Studio.Amber, Offset(size.width * mark, -4f), Offset(size.width * mark, size.height + 4f), strokeWidth = 3.dp.toPx())
    }
}

// ---- Tab lane

@Composable
private fun LanePage(vm: TrainerViewModel, amp: AmpViewModel, stopOtherJam: () -> Unit) {
    val ex = vm.exercise ?: return
    LockLandscape()
    val bpm = (ex.bpm * vm.tempoPct / 100.0).roundToInt()
    // The song clock, advanced every frame so notes glide.
    var now by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(vm.running) {
        while (true) withFrameNanos { now = vm.songTimeAt(it) }
    }
    val s = vm.scorer
    vm.scoreTick // redraw on every new verdict
    val summary = remember(vm.scoreTick, vm.running) { if (s != null && vm.running) s.summary() else null }

    Column(Modifier.fillMaxSize().background(Studio.Ground)) {
        // Top bar
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Column(Modifier.weight(1f)) {
                Text(ex.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${ex.subtitle} · ${vm.tempoPct}% · $bpm BPM${if (vm.loop) " · looping" else ""}", style = MaterialTheme.typography.labelSmall, color = Studio.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (summary != null && summary.notes > 0) {
                HudStat("${(summary.accuracy * 100).roundToInt()}%", "accuracy")
                HudStat("${s?.streak ?: 0}", "streak")
            }
            VerdictFlash(vm)
        }
        // The lane
        Box(Modifier.weight(1f).fillMaxWidth()) {
            TabLane(vm, ex, now)
            if (!vm.running) {
                StartOverlay(vm, amp, stopOtherJam)
            } else if (vm.countInBeats > 0) {
                Text(
                    "${vm.countInBeats}",
                    fontFamily = GroteskFamily,
                    fontSize = 56.sp,
                    fontWeight = FontWeight.Bold,
                    color = Studio.Amber,
                    modifier = Modifier.align(Alignment.Center).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        // Bottom controls
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(nowReadout(vm, ex, now), style = MaterialTheme.typography.bodySmall, color = Studio.Muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            OutlinedButton(onClick = { vm.changeTempo(-10) }, enabled = vm.tempoPct > 50) { Text("Slower") }
            OutlinedButton(onClick = { vm.changeTempo(10) }, enabled = vm.tempoPct < 120) { Text("Faster") }
            OutlinedButton(
                onClick = vm::toggleLoop,
                colors = if (vm.loop) ButtonDefaults.outlinedButtonColors(containerColor = Studio.AmberDeep, contentColor = Studio.Amber) else ButtonDefaults.outlinedButtonColors(),
            ) { Text("Loop") }
            if (vm.running) Button(onClick = { vm.stopRun(score = true) }) { Text("Stop") }
        }
    }
}

@Composable
private fun HudStat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 10.dp)) {
        Text(value, fontFamily = GroteskFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Studio.Muted)
    }
}

/** "Perfect" / "Late 60 ms" / "Miss" for the newest note. */
@Composable
private fun VerdictFlash(vm: TrainerViewModel) {
    val j = vm.scorer?.lastJudgement
    val (text, color) = when (j?.verdict) {
        null -> "" to Studio.Muted
        Verdict.PERFECT -> "Perfect" to HitGreen
        Verdict.EARLY -> "Early ${abs(j.offsetMs).roundToInt()} ms" to Studio.Amber
        Verdict.LATE -> "Late ${abs(j.offsetMs).roundToInt()} ms" to Studio.Amber
        Verdict.MISS -> "Miss" to MissRed
    }
    Text(
        if (vm.running) text else "",
        color = color,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.widthIn(min = 108.dp).padding(end = 12.dp),
        maxLines = 1,
    )
}

private fun nowReadout(vm: TrainerViewModel, ex: Exercise, now: Double): String {
    val s = vm.scorer ?: return ""
    if (!vm.running) return "Tip: ${ex.tip}"
    val t = if (s.loop) now.mod(s.lengthSec) else now
    val i = ex.notes.indexOfFirst { it.beat * s.beatSec >= t - 0.15 }
    val note = ex.notes.getOrNull(if (i < 0 && s.loop) 0 else i) ?: return "Last note!"
    val next = ex.notes.getOrNull(i + 1) ?: if (s.loop) ex.notes.first() else null
    val heard = vm.lastHeardMidi?.let { " · you played ${Guitar.noteName(it)}" } ?: ""
    return "Now: ${Guitar.STRING_NAMES[note.string]} string, fret ${note.fret} (${Guitar.noteName(note.midi)})" +
        (next?.let { " · next ${Guitar.noteName(it.midi)}" } ?: "") + heard
}

@Composable
private fun StartOverlay(vm: TrainerViewModel, amp: AmpViewModel, stopOtherJam: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Studio.Ground.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(16.dp)) {
            if (!amp.running) {
                Text("Audio is off. The trainer needs to hear your guitar.", color = Studio.Ink)
                Button(onClick = amp::toggleAudio) { Text("Start audio") }
            } else {
                Button(
                    onClick = { stopOtherJam(); vm.start() },
                    modifier = Modifier.height(56.dp).widthIn(min = 200.dp),
                ) { Text("Start", fontSize = 18.sp) }
                Text(
                    "One bar of count-in, then play the notes as they reach the yellow line.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Studio.Muted,
                )
                if (vm.latencyMs == null) {
                    TextButton(onClick = vm::openSetup) { Text("Timing not measured yet — run the setup check") }
                }
            }
        }
    }
}

/** The scrolling tab: strings across, notes slide right-to-left into the "now" line. */
@Composable
private fun TabLane(vm: TrainerViewModel, ex: Exercise, now: Double) {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val fretStyle = TextStyle(fontFamily = GroteskFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Studio.Ink)
    val darkStyle = fretStyle.copy(color = Studio.Ground)
    val labelStyle = TextStyle(fontFamily = InterFamily, fontSize = 11.sp, color = Studio.Muted)
    val stringLabels = arrayOf("e", "B", "G", "D", "A", "E")
    val s = vm.scorer
    val beatSec = s?.beatSec ?: (60.0 / ex.bpm)
    val lengthSec = s?.lengthSec ?: (ex.lengthBeats * beatSec)
    val loop = vm.loop

    run {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Tab lane for ${ex.title}" }) {
            val gutter = 28.dp.toPx()
            val top = 18.dp.toPx()
            val bottom = size.height - 14.dp.toPx()
            val gap = (bottom - top) / 5f
            val nowX = gutter + (size.width - gutter) * 0.22f
            // About one and a half bars ahead are visible.
            val pxPerSec = ((size.width - nowX) / (ex.beatsPerBar * 1.5 * beatSec)).toFloat().coerceAtLeast(60.dp.toPx())
            val startSec = now - (nowX - gutter) / pxPerSec
            val endSec = now + (size.width - nowX) / pxPerSec
            fun x(t: Double) = nowX + ((t - now) * pxPerSec).toFloat()

            // Hit zone and now line
            drawRect(Studio.AmberDeep.copy(alpha = 0.6f), Offset(nowX - 22.dp.toPx(), 0f), Size(44.dp.toPx(), size.height))
            // Strings
            for (i in 0..5) {
                val y = top + gap * i
                drawLine(Studio.Line, Offset(gutter, y), Offset(size.width, y), strokeWidth = (1f + i * 0.35f).dp.toPx())
                val l = measurer.measure(stringLabels[i], labelStyle)
                drawText(l, topLeft = Offset((gutter - l.size.width) / 2f, y - l.size.height / 2f))
            }
            // Bar and beat lines (bar 1 of the exercise at t = 0; the lead-in shows beats too)
            val firstBeat = floor(startSec / beatSec).toInt()
            val lastBeat = floor(endSec / beatSec).toInt()
            for (b in firstBeat..lastBeat) {
                val bx = x(b * beatSec)
                if (bx < gutter) continue
                val barLine = b.mod(ex.beatsPerBar) == 0
                drawLine(
                    if (barLine) Studio.Muted.copy(alpha = 0.5f) else Studio.Line.copy(alpha = 0.6f),
                    Offset(bx, top - 10.dp.toPx()), Offset(bx, bottom + 10.dp.toPx()),
                    strokeWidth = if (barLine) 1.5.dp.toPx() else 1.dp.toPx(),
                )
            }
            // Notes
            val passes = if (loop) (floor(startSec / lengthSec).toInt().coerceAtLeast(0))..(floor(endSec / lengthSec).toInt()) else 0..0
            val head = 30.dp.toPx()
            for (pass in passes) {
                ex.notes.forEachIndexed { i, n ->
                    val t = pass * lengthSec + n.beat * beatSec
                    val tail = (n.beats * beatSec * pxPerSec).toFloat()
                    val nx = x(t)
                    if (nx + tail < gutter || nx - head > size.width) return@forEachIndexed
                    val y = top + gap * n.string
                    val j = s?.judgement(pass, i)
                    val fill = when (j?.verdict) {
                        Verdict.PERFECT -> HitGreen
                        Verdict.EARLY, Verdict.LATE -> Studio.Amber
                        Verdict.MISS -> Studio.Panel
                        null -> Studio.PanelHigh
                    }
                    val edge = when (j?.verdict) {
                        Verdict.MISS -> MissRed
                        null -> if (t >= now - 0.15) Studio.Ink.copy(alpha = 0.7f) else Studio.Muted
                        else -> fill
                    }
                    // Sustain tail
                    drawRoundRect(
                        fill.copy(alpha = if (j?.verdict == Verdict.MISS) 0.25f else 0.35f),
                        Offset(nx, y - 4.dp.toPx()), Size((tail - head / 2).coerceAtLeast(0f), 8.dp.toPx()),
                        CornerRadius(4.dp.toPx()),
                    )
                    drawRoundRect(fill, Offset(nx - head / 2, y - head / 2), Size(head, head), CornerRadius(8.dp.toPx()))
                    drawRoundRect(edge, Offset(nx - head / 2, y - head / 2), Size(head, head), CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
                    val dark = j != null && j.verdict != Verdict.MISS
                    val l = measurer.measure("${n.fret}", if (dark) darkStyle else fretStyle)
                    drawText(l, topLeft = Offset(nx - l.size.width / 2f, y - l.size.height / 2f))
                }
            }
            // Now line on top
            drawLine(Studio.Amber, Offset(nowX, 0f), Offset(nowX, size.height), strokeWidth = 3.dp.toPx())
        }
    }
}

/** Landscape while this is on screen; back to the user's setting after. */
@Composable
private fun LockLandscape() {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity) {
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity.requestedOrientation = before }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

// ---- Wait mode

@Composable
private fun WaitPage(vm: TrainerViewModel, amp: AmpViewModel, stopOtherJam: () -> Unit) {
    val ex = vm.exercise ?: return
    vm.scoreTick
    val w = vm.waiter
    val target = w?.target
    Column(Modifier.fillMaxSize()) {
        PageHeader(ex.title, "Wait mode · ${ex.subtitle}", onBack = vm::back) {
            if (w != null) Text("${w.index + (if (w.done) 0 else 1)} / ${ex.notes.size}", color = Studio.Muted, modifier = Modifier.padding(end = 16.dp))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AudioOffBanner(amp)
            if (!vm.running || w == null || target == null) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Take your time", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Each note waits for you. Play it and let it ring for a moment; the next one appears. No band, no clock.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Studio.Muted,
                    )
                    Button(onClick = { stopOtherJam(); vm.start() }, enabled = amp.running, modifier = Modifier.height(52.dp)) { Text("Start") }
                }
                Fretboard(ex.notes.first(), null)
            } else {
                // Target and what was heard
                val hz = vm.pitchHz
                val off = if (hz > 0) semitonesFrom(hz, target.midi) else null
                val onIt = off != null && abs(off) <= 0.4
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("PLAY", style = MaterialTheme.typography.labelMedium, color = Studio.Muted)
                        Text(Guitar.noteName(target.midi), fontFamily = GroteskFamily, fontSize = 56.sp, fontWeight = FontWeight.Bold, color = if (onIt) HitGreen else Studio.Amber)
                        Text("${Guitar.STRING_NAMES[target.string]} string, fret ${target.fret}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Text("I HEAR", style = MaterialTheme.typography.labelMedium, color = Studio.Muted)
                        if (hz > 0) {
                            val heard = noteFor(hz.toFloat())
                            Text(heard.note, fontFamily = GroteskFamily, fontSize = 36.sp, fontWeight = FontWeight.Bold, color = if (onIt) HitGreen else Studio.Ink)
                            Text(
                                when {
                                    onIt -> "That's it — hold it"
                                    off!! > 0 -> "Too high"
                                    else -> "Too low"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Studio.Muted,
                            )
                        } else {
                            Text("…", fontFamily = GroteskFamily, fontSize = 36.sp, color = Studio.Muted)
                            Text("Listening", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
                        }
                    }
                }
                Fretboard(target, if (onIt) HitGreen else null)
                // Coming up
                Text("COMING UP", style = MaterialTheme.typography.labelMedium, color = Studio.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ex.notes.drop(w.index + 1).take(8).forEach { n ->
                        Column(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(Studio.Panel).padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("${n.fret}", fontFamily = GroteskFamily, fontWeight = FontWeight.Bold)
                            Text(arrayOf("e", "B", "G", "D", "A", "E")[n.string], style = MaterialTheme.typography.labelSmall, color = Studio.Muted)
                        }
                    }
                }
                Text("Wrong notes so far: ${w.wrongNotes}", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
            }
        }
        if (vm.running) {
            OutlinedButton(onClick = { vm.stopRun(score = true) }, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("Finish here") }
        }
    }
}

/** Frets 0–15, the target note marked. */
@Composable
private fun Fretboard(target: com.bcova.namplayer.trainer.TabNote, hitColor: Color?) {
    val frets = 15
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)).background(Studio.Panel)
            .semantics { contentDescription = "Fretboard: ${Guitar.STRING_NAMES[target.string]} string, fret ${target.fret}" },
    ) {
        val left = 22.dp.toPx()
        val right = size.width - 8.dp.toPx()
        val top = 16.dp.toPx()
        val bottom = size.height - 16.dp.toPx()
        val fw = (right - left) / frets
        val gap = (bottom - top) / 5f
        // Inlays
        listOf(3, 5, 7, 9, 15).forEach { f ->
            drawCircle(Studio.Line, 4.dp.toPx(), Offset(left + (f - 0.5f) * fw, (top + bottom) / 2))
        }
        drawCircle(Studio.Line, 4.dp.toPx(), Offset(left + 11.5f * fw, top + gap * 1.5f))
        drawCircle(Studio.Line, 4.dp.toPx(), Offset(left + 11.5f * fw, top + gap * 3.5f))
        for (f in 0..frets) {
            val fx = left + f * fw
            drawLine(if (f == 0) Studio.Ink else Studio.Muted.copy(alpha = 0.5f), Offset(fx, top), Offset(fx, bottom), strokeWidth = if (f == 0) 4.dp.toPx() else 1.5.dp.toPx())
        }
        for (i in 0..5) {
            val y = top + gap * i
            drawLine(Studio.Muted, Offset(left, y), Offset(right, y), strokeWidth = (1f + i * 0.3f).dp.toPx())
        }
        val tx = if (target.fret == 0) left - 11.dp.toPx() else left + (target.fret - 0.5f) * fw
        val ty = top + gap * target.string
        drawCircle(hitColor ?: Studio.Amber, 10.dp.toPx(), Offset(tx, ty))
    }
}

// ---- Results

@Composable
private fun ResultsPage(vm: TrainerViewModel) {
    val r = vm.result ?: return
    Column(Modifier.fillMaxSize()) {
        PageHeader("Results", r.exercise.subtitle, onBack = vm::back)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val lane = r.lane
            if (lane != null) {
                val pct = (lane.accuracy * 100).roundToInt()
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("$pct%", fontFamily = GroteskFamily, fontSize = 64.sp, fontWeight = FontWeight.Bold, color = if (pct >= 90) HitGreen else if (pct >= 60) Studio.Amber else Studio.Ink)
                    Text("of ${lane.notes} notes hit at ${r.tempoPct}% tempo", color = Studio.Muted)
                    if (r.newBest) Text("New best!", color = Studio.Amber, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    if (r.stoppedEarly) Text("Stopped early: counts for your streak, not your best.", style = MaterialTheme.typography.bodySmall, color = Studio.Muted, modifier = Modifier.padding(top = 6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Perfect", "${lane.perfect}", HitGreen, Modifier.weight(1f))
                    StatTile("Early", "${lane.early}", Studio.Amber, Modifier.weight(1f))
                    StatTile("Late", "${lane.late}", Studio.Amber, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Missed", "${lane.missed}", MissRed, Modifier.weight(1f))
                    StatTile("Wrong notes", "${lane.wrongNotes}", Studio.Muted, Modifier.weight(1f))
                    StatTile("Best streak", "${lane.bestStreak}", Studio.Ink, Modifier.weight(1f))
                }
                // Timing tendency
                val mean = lane.meanOffsetMs
                InfoCard(
                    "Timing",
                    when {
                        lane.hits == 0 -> "No notes hit yet, so no timing read."
                        mean < -15 -> "You tend to rush: about ${abs(mean).roundToInt()} ms ahead of the beat. Relax and let the band lead."
                        mean > 15 -> "You tend to drag: about ${mean.roundToInt()} ms behind the beat. Pick a little earlier."
                        else -> "Right on the beat (average ${if (mean >= 0) "+" else ""}${mean.roundToInt()} ms)."
                    },
                )
                // By string
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("By string", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    lane.byString.forEachIndexed { i, acc ->
                        if (acc == null) return@forEachIndexed
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Guitar.STRING_NAMES[i], style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(56.dp))
                            Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Studio.Line)) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(acc.toFloat()).background(if (acc >= 0.9) HitGreen else Studio.Amber))
                            }
                            Text("${(acc * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(44.dp).padding(start = 8.dp))
                        }
                    }
                }
                lane.troubleBar?.let { bar ->
                    val ex = r.exercise
                    val to = (bar + 2).coerceAtMost(ex.bars)
                    val label = if (to - bar == 1) "bar ${bar + 1}" else "bars ${bar + 1}–$to"
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.AmberDeep).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Trouble spot: bar ${bar + 1}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Studio.Amber)
                        Text("You hit ${(lane.troubleBarAccuracy * 100).roundToInt()}% there. Loop $label slower until it's easy, then speed back up.", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = vm::practiceTroubleSpot) { Text("Loop $label at ${(r.tempoPct - 20).coerceAtLeast(50)}%") }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("${r.waitFirstTryPct}%", fontFamily = GroteskFamily, fontSize = 64.sp, fontWeight = FontWeight.Bold, color = if (r.waitFirstTryPct >= 90) HitGreen else Studio.Amber)
                    Text("found on the first try (${r.waitNotes} notes)", color = Studio.Muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Wrong notes", "${r.waitWrong}", Studio.Muted, Modifier.weight(1f))
                    StatTile("Per note", "${(r.waitAverageSec * 10).roundToInt() / 10.0} s", Studio.Ink, Modifier.weight(1f))
                }
                InfoCard(
                    "Next step",
                    if (r.waitFirstTryPct >= 80) "You know where the notes are. Try it in the tab lane at a slow tempo."
                    else "Run it again in wait mode until the shape feels familiar.",
                )
            }
        }
        // Actions
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val lane = r.lane
            if (r.mode == TrainerMode.WAIT) {
                OutlinedButton(onClick = { vm.playAgain() }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Again") }
                Button(onClick = { vm.open(r.exercise, TrainerMode.LANE); vm.playAgain(70) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Tab lane at 70%") }
            } else {
                val ready = lane != null && lane.accuracy >= 0.9 && r.tempoPct < 120
                OutlinedButton(onClick = { vm.playAgain() }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Again") }
                if (ready) Button(onClick = { vm.playAgain(r.tempoPct + 10) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Faster: ${r.tempoPct + 10}%") }
                else Button(onClick = { vm.playAgain((r.tempoPct - 10).coerceAtLeast(50)) }, modifier = Modifier.weight(1f).height(52.dp), enabled = r.tempoPct > 50) { Text("Slower: ${(r.tempoPct - 10).coerceAtLeast(50)}%") }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, fontFamily = GroteskFamily, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Studio.Muted, maxLines = 1)
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(body, style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
    }
}
