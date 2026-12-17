package com.bcova.namplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.em
import com.bcova.namplayer.t3k.BlockKind
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.bcova.namplayer.R
import com.bcova.namplayer.t3k.Tone
import com.bcova.namplayer.t3k.T3kUser

/** Full TONE3000 logo: show this first, at entry points (TONE3000 design rule 7). */
@Composable
fun T3kLogo(modifier: Modifier = Modifier, height: Dp = 24.dp) {
    Image(
        painter = painterResource(R.drawable.t3k_logo_full),
        contentDescription = "TONE3000",
        modifier = modifier.height(height),
        contentScale = ContentScale.Fit,
    )
}

/** Compact T3K mark: for buttons and signal-block markers, after the full logo has been seen. */
@Composable
fun T3kMark(modifier: Modifier = Modifier, height: Dp = 14.dp) {
    Image(
        painter = painterResource(R.drawable.t3k_logo_mark),
        contentDescription = "From TONE3000",
        modifier = modifier.height(height),
        contentScale = ContentScale.Fit,
    )
}

@Composable
fun ToneImage(url: String?, modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    val shape = RoundedCornerShape(corner)
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
fun Avatar(url: String?, size: Dp = 20.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else {
            Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(size * 0.7f))
        }
    }
}

/** "@username" with avatar: creators are always credited (TONE3000 design rule 4). */
@Composable
fun CreatorRow(user: T3kUser, avatarSize: Dp = 18.dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(user.avatarUrl, avatarSize)
        Spacer(Modifier.width(6.dp))
        Text(
            "@${user.username}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun Chip(text: String, color: Color = Studio.Line, textColor: Color = Color(0xFFC9C9CE)) {
    Surface(color = color, shape = RoundedCornerShape(5.dp)) {
        Text(
            text.uppercase(),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            letterSpacing = 0.04.em,
        )
    }
}

/** Round ▶ / ❚❚ button for hearing a tone. Filled amber while it's the one previewing. */
@Composable
fun PreviewButton(active: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) Studio.Amber else Color.Transparent)
            .border(1.dp, if (active) Studio.Amber else Studio.Line, CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.PlayArrow,
            contentDescription = label,
            tint = if (active) Studio.Ground else Studio.Ink,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** One row in a tone list: image, title, gear type, format, creator, preview and favorite. */
@Composable
fun ToneRow(
    tone: Tone,
    favorite: Boolean? = null,
    onFavorite: () -> Unit = {},
    previewing: Boolean = false,
    onPreview: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToneImage(tone.imageUrl, Modifier.size(56.dp), corner = 12.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tone.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tone.gearLabel.isNotEmpty()) Chip(tone.gearLabel)
                Chip(tone.formatLabel)
                if (!tone.isSupported) Chip("Not supported", Studio.Danger.copy(alpha = 0.25f), Studio.Ink)
                Text(
                    "@${tone.user.username}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Studio.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onPreview != null && tone.isSupported) {
            Spacer(Modifier.width(8.dp))
            PreviewButton(previewing, if (previewing) "Previewing ${tone.title}" else "Preview ${tone.title}", onPreview)
        }
        if (favorite != null) FavoriteButton(favorite, onFavorite)
    }
}

/** A block kind's colors and short code, used in chain rows, tiles and Live mode. */
data class KindStyle(val code: String, val tint: Color, val deep: Color, val pedal: Color)

fun kindStyle(kind: BlockKind): KindStyle = when (kind) {
    BlockKind.PEDAL -> KindStyle("PDL", Studio.Green, Studio.GreenDeep, Color(0xFF3DDC84))
    BlockKind.AMP -> KindStyle("AMP", Studio.Amber, Studio.AmberDeep, Color(0xFFFF9F43))
    BlockKind.CAB -> KindStyle("CAB", Studio.Blue, Studio.BlueDeep, Color(0xFF6CB6FF))
    BlockKind.OUTBOARD -> KindStyle("OUT", Color(0xFFFFD166), Color(0xFF2A2614), Color(0xFFFFD166))
    BlockKind.SPACE -> KindStyle("SPC", Color(0xFFC39BFF), Color(0xFF221B2E), Color(0xFFC39BFF))
    BlockKind.ANY -> KindStyle("ANY", Color(0xFFC9C9CE), Color(0xFF1E1E22), Color(0xFFB8BEC8))
}

/** The square tile with a block kind's code ("AMP"). */
@Composable
fun KindTile(kind: BlockKind, size: Dp = 44.dp) {
    val k = kindStyle(kind)
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(k.deep), contentAlignment = Alignment.Center) {
        Text(k.code, color = k.tint, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

/**
 * A rotary knob: drag up/down (or right/left) to turn it. Shows an amber arc from 7 to 5 o'clock.
 * Screen readers can set it like a slider.
 */
@Composable
fun Knob(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 56.dp,
    /** Second line under the value (e.g. "+8 dB"); every knob reserves the space so rows line up. */
    detailText: String = "",
    /** Double-tap the knob to jump back here. null = no reset. */
    defaultValue: Float? = null,
) {
    val span = range.endInclusive - range.start
    val fraction = ((value - range.start) / span).coerceIn(0f, 1f)
    val latest by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val haptics = LocalHapticFeedback.current
    Column(
        modifier
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { v -> onChange(v.coerceIn(range.start, range.endInclusive)); true }
                if (defaultValue != null) {
                    customActions = listOf(CustomAccessibilityAction("Reset $label") { onChange(defaultValue); true })
                }
            }
            .alpha(if (enabled) 1f else 0.45f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            Modifier
                .size(size)
                .pointerInput(range) {
                    // A full turn is about 200 px of dragging.
                    detectDragGestures { pointer, drag ->
                        pointer.consume()
                        val delta = (drag.x - drag.y) / 200f * span
                        change((latest + delta).coerceIn(range.start, range.endInclusive))
                    }
                }
                .pointerInput(defaultValue) {
                    if (defaultValue != null) {
                        detectTapGestures(onDoubleTap = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            change(defaultValue)
                        })
                    }
                },
        ) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2 + 2.dp.toPx()
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - inset * 2, this.size.height - inset * 2)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(Studio.Line, 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(Studio.Amber, 135f, 270f * fraction, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            val r = this.size.minDimension * 0.27f
            drawCircle(Color(0xFF1E1E22), r)
            val angle = Math.toRadians((135.0 + 270.0 * fraction))
            val c = center
            drawLine(
                Studio.Ink,
                c + androidx.compose.ui.geometry.Offset((cos(angle) * r * 0.35f).toFloat(), (sin(angle) * r * 0.35f).toFloat()),
                c + androidx.compose.ui.geometry.Offset((cos(angle) * r * 0.9f).toFloat(), (sin(angle) * r * 0.9f).toFloat()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Spacer(Modifier.height(6.dp))
        // Fixed one-line slots, centered, so every knob in a row lines up whatever its text.
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = Color(0xFFC9C9CE),
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            valueText,
            style = MaterialTheme.typography.labelMedium,
            color = Studio.Ink,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            detailText,
            style = MaterialTheme.typography.labelSmall,
            color = Studio.Muted,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** On/off switch in the Studio style (amber when on). */
@Composable
fun StudioSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.semantics { contentDescription = label },
        colors = SwitchDefaults.colors(
            checkedThumbColor = Studio.Ground,
            checkedTrackColor = Studio.Amber,
            checkedBorderColor = Studio.Amber,
            uncheckedThumbColor = Studio.Muted,
            uncheckedTrackColor = Color(0xFF2E2E34),
            uncheckedBorderColor = Color(0xFF2E2E34),
        ),
    )
}

/** Heart button: filled when the tone is in your TONE3000 favorites. */
@Composable
fun FavoriteButton(favorite: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            contentDescription = if (favorite) "Remove from favorites" else "Add to favorites",
            tint = if (favorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Opens TONE3000. Always reachable wherever tones are shown.
 * [fullLogo]: use the full TONE3000 logo at entry points (e.g. the signal chain), and the compact
 * T3K mark inside list views where the user has already seen the full logo (design rule 7).
 */
@Composable
fun BrowseT3kButton(onClick: () -> Unit, modifier: Modifier = Modifier, fullLogo: Boolean = false) {
    Button(onClick = onClick, modifier = modifier.height(52.dp)) {
        Text("Browse", fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        // The logo sits on a dark pill so its yellow stays readable on the yellow button.
        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color.Black).padding(horizontal = 6.dp, vertical = 4.dp)) {
            if (fullLogo) T3kLogo(height = 16.dp) else T3kMark(height = 16.dp)
        }
    }
}
