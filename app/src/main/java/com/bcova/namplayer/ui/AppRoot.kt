package com.bcova.namplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bcova.namplayer.audio.PedalController
import com.bcova.namplayer.rig.LoadedTone
import com.bcova.namplayer.rig.PedalAction
import com.bcova.namplayer.t3k.BlockTarget

@Composable
fun AppRoot(
    amp: AmpViewModel = viewModel(),
    t3k: T3kViewModel = viewModel(),
    // Created up front so looper/metronome footswitches work from any screen.
    practice: PracticeViewModel = viewModel(),
    trainer: TrainerViewModel = viewModel(),
) {
    BackHandler(enabled = t3k.backStack.size > 1) { t3k.back() }
    BackHandler(enabled = t3k.backStack.size == 1 && t3k.mainTab != MainTab.RIG) { t3k.selectMainTab(MainTab.RIG) }

    // Footswitch "Tuner on/off": open or close the tuner from any screen.
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        PedalController.get(context).actions.collect { action ->
            if (action == PedalAction.TUNER) {
                if (t3k.screen == Screen.Tuner) t3k.back() else t3k.push(Screen.Tuner)
            }
        }
    }

    val audioMayBlock = amp.running && !amp.sharedAudio
    val stopAudio = { if (amp.running) amp.toggleAudio() }

    // The outer frame keeps content clear of the status/navigation bars once, for every screen.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (val s = t3k.screen) {
                    Screen.Player, Screen.Live, Screen.Practice -> when (t3k.mainTab) {
                        MainTab.RIG -> RigScreen(
                            vm = amp,
                            onBrowse = t3k::openBrowser,
                            onTuner = { t3k.push(Screen.Tuner) },
                            onSettings = { t3k.push(Screen.Settings) },
                        )
                        MainTab.BROWSE ->
                            if (t3k.signedIn) LibraryScreen(BlockTarget.AUTO, t3k, asTab = true)
                            else PartnershipScreen(BlockTarget.AUTO, t3k, asTab = true)
                        MainTab.PRACTICE ->
                            if (trainer.page != TrainerPage.HOME) TrainerHost(trainer, amp, practice)
                            else PracticeScreen(amp, onBack = null, vm = practice, trainer = trainer)
                        MainTab.LIVE -> LiveScreen(amp, onTuner = { t3k.push(Screen.Tuner) })
                    }
                    is Screen.Partnership -> PartnershipScreen(s.target, t3k)
                    is Screen.Library -> LibraryScreen(s.target, t3k)
                    is Screen.Search -> SearchScreen(s.target, t3k)
                    is Screen.Similar -> SimilarScreen(s.target, t3k)
                    is Screen.Creators -> CreatorsScreen(s.target, t3k)
                    Screen.Tuner -> TunerScreen(amp, onBack = { t3k.back() })
                    Screen.Settings -> SettingsScreen(
                        amp,
                        onBack = { t3k.back() },
                        signedInAs = if (t3k.signedIn) (t3k.user?.username ?: "signed in") else null,
                        onSignOut = t3k::signOut,
                    )
                    is Screen.ToneDetail -> ToneDetailScreen(
                        t3k,
                        audioMayBlock = audioMayBlock,
                        onStopAudio = stopAudio,
                        onInstall = {
                            t3k.installSelected { file, tone, model, target ->
                                // Into the block the user was choosing for; from the Browse tab, a block that fits the tone.
                                amp.loadFile(
                                    target.blockId,
                                    if (target.isAuto) BlockTarget.kindFor(tone) else target.kind,
                                    file,
                                    LoadedTone(
                                        toneId = tone.id,
                                        title = tone.title,
                                        imageUrl = tone.imageUrl,
                                        gearLabel = tone.gearLabel,
                                        formatLabel = tone.formatLabel,
                                        creator = tone.user.username,
                                        modelName = model.name,
                                    ),
                                ).also { error -> if (error == null && tone.gear == "amp") amp.checkCabAfterAmpHead() }
                            }
                        },
                    )
                }
            }
            // A trainer run takes the whole screen.
            val trainerFull = t3k.mainTab == MainTab.PRACTICE && trainer.page != TrainerPage.HOME
            if (t3k.backStack.size == 1 && !trainerFull) BottomTabs(t3k.mainTab, t3k::selectMainTab)
        }
    }

    t3k.previewTone?.let { tone ->
        val target = when (val s = t3k.screen) {
            is Screen.Library -> s.target
            is Screen.Search -> s.target
            is Screen.Similar -> s.target
            is Screen.Creators -> s.target
            else -> BlockTarget.AUTO
        }
        PreviewSheet(
            tone = tone,
            audioMayBlock = audioMayBlock,
            onStopAudio = stopAudio,
            onOpen = { t3k.closePreview(); t3k.openTone(tone, target) },
            onDismiss = t3k::closePreview,
        )
    }

    if (amp.cabTip) {
        AlertDialog(
            onDismissRequest = { amp.dismissCabTip(forever = false) },
            title = { Text("Add a cabinet?") },
            text = {
                Text(
                    "That capture is just the amp head, without a speaker. On its own it sounds harsh and fizzy, " +
                        "like listening straight off the amp's output. Add a cab IR after it for a real speaker sound.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    amp.dismissCabTip(forever = false)
                    t3k.openBrowser(BlockTarget.newBlock(com.bcova.namplayer.t3k.BlockKind.CAB))
                }) { Text("Find a cab IR") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { amp.dismissCabTip(forever = true) }) { Text("Don't ask again") }
                    TextButton(onClick = { amp.dismissCabTip(forever = false) }) { Text("Not now") }
                }
            },
        )
    }

    (t3k.message ?: amp.message)?.let { msg ->
        val dismiss = { if (t3k.message != null) t3k.dismissMessage() else amp.dismissMessage() }
        AlertDialog(
            onDismissRequest = dismiss,
            confirmButton = { TextButton(onClick = dismiss) { Text("OK") } },
            text = { Text(msg) },
        )
    }
}

/** Rig · Browse · Practice · Live. */
@Composable
private fun BottomTabs(current: MainTab, onSelect: (MainTab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Studio.Ground)) {
        HorizontalDivider(color = Color(0xFF1E1E22))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            MainTab.entries.forEach { tab ->
                val on = tab == current
                val color = if (on) Studio.Amber else Studio.Muted
                Column(
                    Modifier
                        .weight(1f)
                        .height(60.dp)
                        .clickable(role = Role.Tab) { onSelect(tab) }
                        .semantics { selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    when (tab) {
                        MainTab.BROWSE -> Icon(Icons.Default.Search, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                        else -> TabGlyph(tab, color)
                    }
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = color,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

/** Simple line icons for the tabs: an amp, a clock, a grid of pedals. */
@Composable
private fun TabGlyph(tab: MainTab, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val s = size.width
        val stroke = Stroke(1.8.dp.toPx())
        when (tab) {
            MainTab.RIG -> {
                drawRoundRect(color, Offset(s * 0.12f, s * 0.25f), Size(s * 0.76f, s * 0.5f), CornerRadius(s * 0.08f), style = stroke)
                drawCircle(color, s * 0.09f, Offset(s * 0.34f, s * 0.5f), style = stroke)
                drawCircle(color, s * 0.09f, Offset(s * 0.66f, s * 0.5f), style = stroke)
            }
            MainTab.PRACTICE -> {
                drawCircle(color, s * 0.34f, center, style = stroke)
                drawLine(color, center, Offset(s * 0.5f, s * 0.3f), strokeWidth = stroke.width)
                drawLine(color, center, Offset(s * 0.64f, s * 0.6f), strokeWidth = stroke.width)
            }
            else -> {
                val box = s * 0.33f
                for (x in 0..1) for (y in 0..1) {
                    drawRoundRect(
                        color,
                        Offset(s * 0.13f + x * (box + s * 0.08f), s * 0.13f + y * (box + s * 0.08f)),
                        Size(box, box),
                        CornerRadius(s * 0.07f),
                        style = stroke,
                    )
                }
            }
        }
    }
}
