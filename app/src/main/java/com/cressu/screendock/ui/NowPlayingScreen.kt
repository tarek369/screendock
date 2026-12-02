package com.cressu.screendock.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.cressu.screendock.remote.RemoteCommand
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cressu.screendock.R
import com.cressu.screendock.service.NowPlaying
import com.cressu.screendock.ui.components.AuroraBackground
import com.cressu.screendock.ui.components.StatusChip
import com.cressu.screendock.ui.theme.AccentGradient
import com.cressu.screendock.ui.theme.Palette

/**
 * Audio mode: big cover art, title / artist / album, progress, sender name,
 * on the aurora background. System bars stay visible (handled by the host).
 */
@Composable
fun NowPlayingScreen(
    nowPlaying: NowPlaying?,
    senderName: String?,
    controlsEnabled: Boolean = false,
    onCommand: (RemoteCommand) -> Unit = {},
    onSeek: (Float) -> Unit = {},
) {
    Box(modifier = Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize())
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            // Wide (tablet landscape / TV): cover left, details right. Narrow: stacked.
            val wide = maxWidth > maxHeight * 1.2f
            if (wide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(nowPlaying?.cover, Modifier.fillMaxHeight(0.85f).aspectRatio(1f))
                    Details(nowPlaying, senderName, controlsEnabled, onCommand, onSeek, Modifier.widthIn(max = 520.dp), TextAlign.Start)
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Cover(nowPlaying?.cover, Modifier.fillMaxWidth(0.82f).widthIn(max = 460.dp).aspectRatio(1f))
                    Spacer(Modifier.height(32.dp))
                    Details(nowPlaying, senderName, controlsEnabled, onCommand, onSeek, Modifier.widthIn(max = 520.dp), TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun Cover(bitmap: Bitmap?, modifier: Modifier) {
    val shape = RoundedCornerShape(28.dp)
    val cd = stringResource(R.string.cd_cover_art)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Palette.white.copy(alpha = 0.06f))
            .border(1.dp, Palette.white.copy(alpha = 0.10f), shape)
            .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = Palette.accent.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxSize(0.4f),
            )
        }
    }
}

@Composable
private fun Details(
    np: NowPlaying?,
    senderName: String?,
    controlsEnabled: Boolean,
    onCommand: (RemoteCommand) -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier,
    align: TextAlign,
) {
    val horizontal = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start
    Column(modifier = modifier, horizontalAlignment = horizontal) {
        Text(
            text = np?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.np_unknown_title),
            style = MaterialTheme.typography.headlineSmall,
            color = Palette.textPrimary,
            textAlign = align,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val artist = np?.artist?.takeIf { it.isNotBlank() }
        val album = np?.album?.takeIf { it.isNotBlank() }
        if (artist != null) {
            Spacer(Modifier.height(6.dp))
            Text(artist, style = MaterialTheme.typography.titleMedium, color = Palette.accent, textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (album != null) {
            Spacer(Modifier.height(2.dp))
            Text(album, style = MaterialTheme.typography.bodyMedium, color = Palette.textSecondary, textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(24.dp))
        ProgressBar(
            positionSec = rememberPosition(np),
            durationSec = np?.durationSec ?: 0f,
            reportKey = np?.progressAtMs ?: 0L,
            onSeek = if (controlsEnabled) onSeek else null,
        )
        if (controlsEnabled) {
            Spacer(Modifier.height(20.dp))
            TransportControls(playing = np?.playing != false, onCommand = onCommand)
        }
        if (!senderName.isNullOrBlank()) {
            Spacer(Modifier.height(24.dp))
            StatusChip(
                text = stringResource(R.string.np_playing_from, senderName),
                color = Palette.ready,
                pulse = false,
            )
        }
    }
}

/**
 * Progress bar. With [onSeek] it is draggable / tappable (and D-pad left/right on TV jumps
 * [SEEK_STEP_SEC]); the chosen position is shown until the sender's next progress report
 * ([reportKey] changes) or [SEEK_HOLD_MS] passes.
 */
@Composable
private fun ProgressBar(
    positionSec: Float,
    durationSec: Float,
    reportKey: Long = 0L,
    onSeek: ((Float) -> Unit)? = null,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    var pendingSec by remember { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(reportKey) { pendingSec = null }
    LaunchedEffect(pendingSec) { if (pendingSec != null) { delay(SEEK_HOLD_MS); pendingSec = null } }

    val seekable = onSeek != null && durationSec > 0f
    val shownSec = dragFraction?.let { it * durationSec } ?: pendingSec ?: positionSec
    val fraction = ClockFormatter.fraction(shownSec, durationSec)
    val pos = ClockFormatter.format(shownSec)
    val dur = if (durationSec > 0f) ClockFormatter.format(durationSec) else "--:--"
    val cd = stringResource(R.string.cd_progress, pos, dur)
    fun commit(sec: Float) {
        val target = sec.coerceIn(0f, durationSec)
        pendingSec = target
        onSeek?.invoke(target)
    }

    var bar = Modifier
        .fillMaxWidth()
        .height(if (seekable) 28.dp else 6.dp)
        .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
    if (seekable) {
        bar = bar
            .pointerInput(durationSec) {
                detectTapGestures { o -> commit((o.x / widthPx).coerceIn(0f, 1f) * durationSec) }
            }
            .pointerInput(durationSec) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragFraction = (o.x / widthPx).coerceIn(0f, 1f) },
                    onDragEnd = { dragFraction?.let { commit(it * durationSec) }; dragFraction = null },
                    onDragCancel = { dragFraction = null },
                    onHorizontalDrag = { change, _ ->
                        dragFraction = (change.position.x / widthPx).coerceIn(0f, 1f)
                    },
                )
            }
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { commit(shownSec - SEEK_STEP_SEC); true }
                    Key.DirectionRight -> { commit(shownSec + SEEK_STEP_SEC); true }
                    else -> false
                }
            }
            .focusable()
    }
    Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = cd }) {
        Box(modifier = bar, contentAlignment = Alignment.CenterStart) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (focused || dragFraction != null) 10.dp else 6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Palette.white.copy(alpha = if (focused) 0.22f else 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .clip(RoundedCornerShape(5.dp))
                        .background(AccentGradient),
                )
            }
        }
        Spacer(Modifier.height(if (seekable) 2.dp else 8.dp))
        Row(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(pos, style = MaterialTheme.typography.labelMedium, color = Palette.textSecondary)
            Text(dur, style = MaterialTheme.typography.labelMedium, color = Palette.textSecondary)
        }
    }
}

private const val SEEK_STEP_SEC = 10f
private const val SEEK_HOLD_MS = 4_000L

/** Position that keeps counting between the sender's (rare) progress reports. */
@Composable
private fun rememberPosition(np: NowPlaying?): Float {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(np) {
        now = SystemClock.elapsedRealtime()
        while (np?.playing == true) {
            delay(TICK_MS)
            now = SystemClock.elapsedRealtime()
        }
    }
    return np?.positionAt(now) ?: 0f
}

private const val TICK_MS = 500L

/** Previous / play-pause / next, sent to the sender over DACP. D-pad focusable for TV. */
@Composable
private fun TransportControls(playing: Boolean, onCommand: (RemoteCommand) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlButton(Icons.Rounded.SkipPrevious, stringResource(R.string.cd_previous_track), 52.dp) {
            onCommand(RemoteCommand.PREVIOUS)
        }
        ControlButton(
            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (playing) R.string.cd_pause else R.string.cd_play),
            68.dp,
            primary = true,
        ) { onCommand(RemoteCommand.PLAY_PAUSE) }
        ControlButton(Icons.Rounded.SkipNext, stringResource(R.string.cd_next_track), 52.dp) {
            onCommand(RemoteCommand.NEXT)
        }
    }
}

@Composable
private fun ControlButton(
    icon: ImageVector,
    description: String,
    size: Dp,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        primary -> Palette.accent
        focused -> Palette.white.copy(alpha = 0.22f)
        else -> Palette.white.copy(alpha = 0.10f)
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .border(if (focused) 2.dp else 0.dp, Palette.white.copy(alpha = if (focused) 0.9f else 0f), CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (primary) Palette.onAccent else Palette.textPrimary, modifier = Modifier.size(size * 0.5f))
    }
}
