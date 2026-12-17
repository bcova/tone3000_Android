package com.bcova.namplayer.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bcova.namplayer.audio.AudioClip
import com.bcova.namplayer.t3k.BlockTarget
import com.bcova.namplayer.t3k.PublicUser
import java.text.NumberFormat
import kotlin.math.roundToInt

// ============================================================================================
// Entry points: "Search by audio" and "Top creators" buttons
// ============================================================================================

/** Two buttons under a search box: find tones by a recording, or by who made them. */
@Composable
fun DiscoverButtons(vm: T3kViewModel, target: BlockTarget, modifier: Modifier = Modifier) {
    val pickAudio = rememberAudioPicker(vm)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = pickAudio, modifier = Modifier.weight(1f)) { Text("Search by audio", maxLines = 1) }
        OutlinedButton(onClick = { vm.openCreators(target) }, modifier = Modifier.weight(1f)) { Text("Top creators", maxLines = 1) }
    }
    AudioSearchSheet(vm, target)
}

/** Opens the phone's file picker for a song or recording; the chosen file is decoded for clipping. */
@Composable
fun rememberAudioPicker(vm: T3kViewModel): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "recording"
            vm.openAudioFile(uri, name.substringBeforeLast('.'))
        }
    }
    return { launcher.launch(arrayOf("audio/*")) }
}

/** Decoding progress, then "which part?": a start slider and a length, plus what gets uploaded. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioSearchSheet(vm: T3kViewModel, target: BlockTarget) {
    vm.audioDecoding?.let { p ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Reading the file…") },
            text = { LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) },
        )
    }
    val source = vm.audioSource ?: return
    var length by remember(source) { mutableDoubleStateOf(minOf(10.0, source.seconds)) }
    var start by remember(source) { mutableDoubleStateOf(0.0) }
    val maxStart = (source.seconds - length).coerceAtLeast(0.0)
    if (start > maxStart) start = maxStart

    ModalBottomSheet(onDismissRequest = vm::closeAudioSource, containerColor = Studio.PanelHigh) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Search by audio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(source.name, color = Studio.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "Pick a few seconds where the guitar plays on its own (a solo, an intro, an isolated stem). TONE3000 finds the captures that sound closest.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("LENGTH", style = SectionLabel)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5.0, 10.0, 20.0, 30.0).filter { it <= source.seconds + 0.01 || it == 5.0 }.forEach { secs ->
                    FilterChip(
                        selected = length == minOf(secs, source.seconds),
                        onClick = { length = minOf(secs, source.seconds) },
                        label = { Text("${secs.toInt()} s") },
                    )
                }
            }
            if (maxStart > 0.5) {
                Text("START AT ${clock(start)} (OF ${clock(source.seconds)})", style = SectionLabel)
                Slider(
                    value = start.toFloat(),
                    onValueChange = { start = it.toDouble() },
                    valueRange = 0f..maxStart.toFloat(),
                    modifier = Modifier.semantics { contentDescription = "Clip start" },
                )
            }
            Text(
                "The ${length.roundToInt()}-second clip (not the whole file) is uploaded to TONE3000 and stored there.",
                style = MaterialTheme.typography.bodySmall,
                color = Studio.Muted,
            )
            Button(
                onClick = { vm.searchByAudio(start, length, target) },
                enabled = length >= AudioClip.MIN_SECONDS,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Find matching tones", fontWeight = FontWeight.Bold) }
        }
    }
}

private fun clock(seconds: Double): String {
    val s = seconds.roundToInt()
    return "%d:%02d".format(java.util.Locale.US, s / 60, s % 60)
}

// ============================================================================================
// Results: "Sounds like this" and Search by Audio
// ============================================================================================

@Composable
fun SimilarScreen(target: BlockTarget, vm: T3kViewModel) {
    val s = vm.similar
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Column(Modifier.weight(1f)) {
                Text(s.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(s.subtitle, style = MaterialTheme.typography.bodySmall, color = Studio.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.padding(horizontal = 16.dp)) { PoweredByT3k() }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = Studio.Line)
        when {
            s.loading -> Column(
                Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                if (s.step.isNotEmpty()) Text(s.step, color = Studio.Muted)
            }
            s.error != null && s.items.isEmpty() -> Text(s.error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
            else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(s.items, key = { it.tone.id + "/" + it.model.id }) { match ->
                    ToneRow(match.tone) { vm.openTone(match.tone, target) }
                    Text(
                        "${(match.similarity * 100).roundToInt()}% match · ${match.model.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (match.similarity >= 0.85) Studio.Green else Studio.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 88.dp, end = 20.dp, bottom = 8.dp),
                    )
                    HorizontalDivider(Modifier.padding(start = 88.dp), color = MaterialTheme.colorScheme.surfaceVariant)
                }
                item {
                    Text(
                        "Matched by sound alone (TONE3000's Tone2Vec), not by names or tags. Tap a tone to hear it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Studio.Muted,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }
        }
    }
}

// ============================================================================================
// Top creators
// ============================================================================================

private val CREATOR_SORTS = listOf("tones" to "Most tones", "downloads" to "Downloads", "favorites" to "Favorites", "models" to "Models")

@Composable
fun CreatorsScreen(target: BlockTarget, vm: T3kViewModel) {
    var query by rememberSaveable { mutableStateOf(vm.creatorQuery) }
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, vm.creators.size) { if (nearEnd) vm.moreCreators() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; vm.searchCreators(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Find a creator by name") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CREATOR_SORTS.forEach { (key, label) ->
                FilterChip(selected = vm.creatorSort == key, onClick = { vm.chooseCreatorSort(key) }, label = { Text(label) })
            }
        }
        Box(Modifier.padding(horizontal = 16.dp)) { PoweredByT3k() }
        HorizontalDivider(Modifier.padding(top = 6.dp), color = Studio.Line)
        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            items(vm.creators, key = { it.id }) { user ->
                CreatorListRow(user, vm.creatorSort, rank = vm.creators.indexOf(user) + 1, showRank = vm.creatorQuery.isBlank()) {
                    vm.openCreator(user.username, target)
                }
                HorizontalDivider(Modifier.padding(start = 76.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            }
            item {
                when {
                    vm.creatorsLoading -> Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                    vm.creatorsError != null -> Text(vm.creatorsError!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
                    vm.creators.isEmpty() -> Text("No creators found.", color = Studio.Muted, modifier = Modifier.padding(20.dp))
                }
            }
        }
    }
}

@Composable
private fun CreatorListRow(user: PublicUser, sort: String, rank: Int, showRank: Boolean, onClick: () -> Unit) {
    val n = NumberFormat.getIntegerInstance()
    val stat = when (sort) {
        "downloads" -> "${n.format(user.downloadsCount)} downloads"
        "favorites" -> "${n.format(user.favoritesCount)} favorites"
        "models" -> "${n.format(user.modelsCount)} models"
        else -> "${n.format(user.tonesCount)} tones"
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (showRank) "$rank" else "", style = MaterialTheme.typography.labelMedium, color = Studio.Muted, modifier = Modifier.width(24.dp))
        Avatar(user.avatarUrl, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(user.shownName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (user.isVerified) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(16.dp).clip(CircleShape).background(Studio.Blue).semantics { contentDescription = "Verified" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Default.Check, contentDescription = null, tint = Studio.Ground, modifier = Modifier.size(12.dp)) }
                }
            }
            Text("@${user.username} · $stat", style = MaterialTheme.typography.bodySmall, color = Studio.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A removable "@creator" filter chip for the search screen. */
@Composable
fun CreatorFilterChip(username: String, onRemove: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(Studio.AmberDeep).clickable(onClick = onRemove)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("@$username  ✕", color = Studio.Amber, style = MaterialTheme.typography.labelLarge)
    }
}

/** "Sounds like this" on a tone's page (A2 NAM captures only). */
@Composable
fun SoundsLikeButton(vm: T3kViewModel, target: BlockTarget) {
    if (!vm.canFindSimilar(vm.detail)) return
    OutlinedButton(onClick = { vm.findSimilar(target) }, modifier = Modifier.fillMaxWidth()) { Text("Find tones that sound like this") }
}
