package com.bcova.namplayer.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bcova.namplayer.t3k.Tone

private const val EMBED_HOST = "www.tone3000.com"

/** TONE3000's official embed player for [toneId] (demo sample only; the app itself does live playing). */
fun embedUrl(toneId: String, compact: Boolean): String =
    "https://$EMBED_HOST/embed/player?tones=$toneId&layout=${if (compact) "compact" else "full"}" +
        "&theme=dark&live=0&ref=ampfield-android"

/**
 * Shows TONE3000's own player, so you can hear a tone before loading it.
 * Allowed by TONE3000 (https://www.tone3000.com/embed/docs); plays count for the creator.
 * Links in it (tone, creator, TONE3000 mark) open in the browser.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TonePlayer(toneId: String, compact: Boolean, modifier: Modifier = Modifier, height: Dp = if (compact) 360.dp else 400.dp) {
    val url = embedUrl(toneId, compact)
    AndroidView(
        modifier = modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp)),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.javaScriptEnabled = true // the player is a web app
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = true // plays only after a tap
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url
                        val inPlayer = u.host == EMBED_HOST && (u.path ?: "").startsWith("/embed/")
                        if (inPlayer || !request.isForMainFrame) return false
                        runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                        return true
                    }
                }
                loadUrl(url)
            }
        },
        update = { view -> if (view.tag != url) { view.tag = url; view.loadUrl(url) } },
        onRelease = { view -> view.stopLoading(); view.destroy() }, // stops the sound when it leaves the screen
    )
}

/** Shown under a player when Ampfield's own audio may block other sound. */
@Composable
fun PreviewAudioHint(show: Boolean, onStopAudio: () -> Unit) {
    if (!show) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Studio.PanelHigh).padding(start = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(
            "Can't hear it? Ampfield's audio is on in lowest-latency mode, which can mute other sound.",
            style = MaterialTheme.typography.bodySmall,
            color = Studio.Muted,
            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
        )
        TextButton(onClick = onStopAudio) { Text("Stop audio") }
    }
}

/** Quick preview from a list's ▶: the player in a sheet, then on to the tone's page to load it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewSheet(
    tone: Tone,
    audioMayBlock: Boolean,
    onStopAudio: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Studio.PanelHigh) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text("Preview", style = SectionLabel)
                Text(tone.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${tone.gearLabel} · ${tone.formatLabel} · @${tone.user.username}", style = MaterialTheme.typography.bodySmall, color = Studio.Muted)
            }
            TonePlayer(tone.id, compact = true)
            PreviewAudioHint(audioMayBlock, onStopAudio)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp)) { Text("Close") }
                Button(onClick = onOpen, modifier = Modifier.weight(1f).height(48.dp)) { Text("Choose model & load") }
            }
        }
    }
}
