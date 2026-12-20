package com.cressu.screendock.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cressu.screendock.R
import com.cressu.screendock.service.AutoQualityStatus
import com.cressu.screendock.service.AutoQualityUi
import com.cressu.screendock.settings.AirPlaySettings
import com.cressu.screendock.ui.components.CapabilityChip
import com.cressu.screendock.ui.components.GradientButton
import com.cressu.screendock.ui.components.PulsingDot
import com.cressu.screendock.ui.components.Segment
import com.cressu.screendock.ui.components.SegmentedControl
import com.cressu.screendock.ui.components.SettingsCard
import com.cressu.screendock.ui.components.Spacer16
import com.cressu.screendock.ui.components.Spacer8
import com.cressu.screendock.ui.theme.Palette

/**
 * Video quality: one "Auto | Custom" choice on top.
 *  - Auto (default) shows what is in use and how it was decided, with "Test again".
 *  - Custom shows the size and frame-rate rows, and warns when they ask for more than this
 *    device's test passed.
 * This keeps every row at four segments or fewer (an "Auto" fifth segment would not fit a phone).
 */
@Composable
fun VideoQualityCard(
    settings: AirPlaySettings,
    receiverRunning: Boolean,
    onChange: (AirPlaySettings) -> Unit,
    onRetest: () -> Unit,
) {
    val status by AutoQualityStatus.state.collectAsState()
    SettingsCard(title = stringResource(R.string.set_card_quality), icon = Icons.Rounded.Tv) {
        SegmentedControl(
            selected = settings.qualityAuto,
            segments = listOf(
                Segment(true, stringResource(R.string.set_quality_auto)),
                Segment(false, stringResource(R.string.set_quality_custom)),
            ),
            onSelect = { auto -> onChange(settings.copy(qualityAuto = auto)) },
        )
        Spacer16()
        AnimatedContent(
            targetState = settings.qualityAuto,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "qualityMode",
        ) { auto ->
            Column {
                if (auto) AutoBody(status, receiverRunning, onRetest) else CustomBody(settings, status, onChange)
            }
        }
    }
}

@Composable
private fun AutoBody(status: AutoQualityUi, receiverRunning: Boolean, onRetest: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.white.copy(alpha = 0.05f), shape)
            .border(1.dp, Palette.white.copy(alpha = 0.08f), shape)
            .padding(16.dp),
    ) {
        Text(
            stringResource(R.string.set_quality_in_use),
            style = MaterialTheme.typography.labelMedium,
            color = Palette.textTertiary,
        )
        Spacer(Modifier.height(4.dp))
        val label = QualityUiLogic.modeLabel(status.advertisedWidth, status.advertisedHeight, status.advertisedFps)
            .takeIf { receiverRunning }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label ?: "—",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.textPrimary,
            )
            if (label != null) {
                Spacer8()
                CapabilityChip(if (status.h265) "H.265" else "H.264")
            }
        }
        Spacer(Modifier.height(10.dp))
        StatusLine(status, receiverRunning)
        if (status.limited && !status.testing) {
            Spacer(Modifier.height(6.dp))
            StatusText(stringResource(R.string.set_quality_limited), Palette.warn)
        }
    }
    if (receiverRunning && !status.testing && (status.tested || status.limited)) {
        Spacer(Modifier.height(12.dp))
        GradientButton(
            text = stringResource(R.string.set_quality_retest),
            icon = Icons.Rounded.Refresh,
            muted = true,
            onClick = onRetest,
        )
    }
    Spacer(Modifier.height(10.dp))
    Text(
        stringResource(R.string.set_quality_auto_hint),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.textTertiary,
    )
}

@Composable
private fun StatusLine(status: AutoQualityUi, receiverRunning: Boolean) {
    when {
        !receiverRunning -> StatusText(stringResource(R.string.set_quality_off), Palette.textTertiary)
        status.testing -> Row(verticalAlignment = Alignment.CenterVertically) {
            PulsingDot(Palette.accent, Modifier.size(8.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.set_quality_testing),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textSecondary,
            )
        }
        status.tested && status.measured -> StatusText(stringResource(R.string.set_quality_measured), Palette.ready, dot = true)
        status.tested -> StatusText(stringResource(R.string.set_quality_specs), Palette.textSecondary, dot = true)
        else -> StatusText(stringResource(R.string.set_quality_pending), Palette.textTertiary)
    }
}

@Composable
private fun StatusText(text: String, color: androidx.compose.ui.graphics.Color, dot: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (dot) {
            PulsingDot(color, Modifier.size(8.dp), pulse = false)
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (dot) Palette.textSecondary else color)
    }
}

@Composable
private fun CustomBody(settings: AirPlaySettings, status: AutoQualityUi, onChange: (AirPlaySettings) -> Unit) {
    Text(stringResource(R.string.set_max_res), style = MaterialTheme.typography.labelMedium, color = Palette.textSecondary)
    Spacer(Modifier.height(8.dp))
    SegmentedControl(
        selected = settings.maxWidth to settings.maxHeight,
        segments = listOf(
            Segment(0 to 0, "Native"),
            Segment(1280 to 720, "720p"),
            Segment(1920 to 1080, "1080p"),
            Segment(3840 to 2160, "4K"),
        ),
        onSelect = { (w, h) -> onChange(settings.copy(maxWidth = w, maxHeight = h)) },
    )
    Spacer16()
    Text(stringResource(R.string.set_fps), style = MaterialTheme.typography.labelMedium, color = Palette.textSecondary)
    Spacer(Modifier.height(8.dp))
    SegmentedControl(
        selected = settings.maxFps,
        segments = listOf(Segment(30, "30 fps"), Segment(60, "60 fps")),
        onSelect = { fps -> onChange(settings.copy(maxFps = fps)) },
    )
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.set_native_hint),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.textTertiary,
    )
    // What is really advertised (the decoder may have lowered the size or rate).
    QualityUiLogic.modeLabel(status.advertisedWidth, status.advertisedHeight, status.advertisedFps)?.let { inUse ->
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.set_quality_in_use_line, inUse + if (status.h265) " · H.265" else " · H.264"),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.textSecondary,
        )
    }
    val exceeds = QualityUiLogic.customExceedsTested(
        status.panelWidth, status.panelHeight,
        settings.maxWidth, settings.maxHeight, settings.maxFps,
        status.bestWidth, status.bestHeight, status.bestFps,
    )
    val best = QualityUiLogic.modeLabel(status.bestWidth, status.bestHeight, status.bestFps)
    if (exceeds && best != null) {
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(R.string.set_quality_custom_warn, best),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.warn,
        )
    }
}
