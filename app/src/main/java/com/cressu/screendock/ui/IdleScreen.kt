package com.cressu.screendock.ui

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.cressu.screendock.R
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.service.AutoQualityStatus
import com.cressu.screendock.service.ReceiverState
import com.cressu.screendock.settings.AirPlaySettings
import com.cressu.screendock.ui.components.AuroraBackground
import com.cressu.screendock.ui.components.BroadcastHero
import com.cressu.screendock.ui.components.CapabilityChip
import com.cressu.screendock.ui.components.GlassCard
import com.cressu.screendock.ui.components.GlassIconButton
import com.cressu.screendock.ui.components.GradientButton
import com.cressu.screendock.ui.components.IconBadge
import com.cressu.screendock.ui.components.PulsingDot
import com.cressu.screendock.ui.theme.Palette
import kotlinx.coroutines.delay

private val CARD_MAX_WIDTH = 620.dp

/** Inputs for the idle (waiting / cooldown / stopped) screen. */
data class IdleUiState(
    val version: String,
    val state: ReceiverState,
    val receiverEnabled: Boolean,
    val settings: AirPlaySettings,
    val selfTestOk: Boolean?,
    val pro: ProUiState,
    val sessionLimitHit: Boolean,
    val cooldownUntilMs: Long,
    val connectHelpDismissed: Boolean,
)

data class IdleActions(
    val onOpenSettings: () -> Unit,
    val onOpenHelp: () -> Unit,
    val onBuyPro: () -> Unit,
    val onDismissNudge: () -> Unit,
    val onStartReceiver: () -> Unit,
    val onDismissConnectHelp: () -> Unit,
    val onOpenHowTo: () -> Unit = {},
)

@Composable
fun IdleScreen(ui: IdleUiState, actions: IdleActions) {
    val failed = ui.selfTestOk == false
    val probing = ui.selfTestOk == null
    val ready = ui.state == ReceiverState.WAITING
    val stopped = !ui.receiverEnabled && !failed

    val nowMs = rememberNowMs(active = ui.cooldownUntilMs > 0L)
    val cooldownLeftMs = if (ui.pro.unlocked) 0L else (ui.cooldownUntilMs - nowMs).coerceAtLeast(0L)
    val inCooldown = cooldownLeftMs > 0L

    val statusText = when {
        failed -> stringResource(R.string.idle_status_core_failed)
        stopped -> stringResource(R.string.idle_status_stopped)
        probing -> stringResource(R.string.idle_status_waking)
        inCooldown -> stringResource(R.string.idle_status_cooldown)
        ready -> stringResource(R.string.idle_status_ready)
        else -> stringResource(R.string.idle_status_starting)
    }
    val statusColor = when {
        failed -> Palette.error
        stopped -> Palette.textSecondary
        probing || inCooldown -> Palette.warn
        ready -> Palette.ready
        else -> Palette.accent
    }

    val showNudge = ui.sessionLimitHit && !ui.pro.unlocked && !inCooldown

    // Ready and nobody connected for a while → swap the guide for the help card.
    val readyIdle = ready && !failed && !stopped && !inCooldown && !showNudge
    var waitedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(readyIdle) {
        waitedMs = 0L
        if (!readyIdle) return@LaunchedEffect
        delay(ConnectHelpPolicy.DELAY_MS)
        waitedMs = ConnectHelpPolicy.DELAY_MS
    }
    val showHelp = ConnectHelpPolicy.shouldShow(
        ready = readyIdle,
        waitedMs = waitedMs,
        successfulSessions = ui.settings.successfulSessions,
        dismissed = ui.connectHelpDismissed,
    )
    val primaryFocus = remember { FocusRequester() }
    val isTv = LocalIsTv.current
    val ctaFocused = inCooldown || showNudge
    val startFocused = !ctaFocused && stopped
    LaunchedEffect(isTv, ctaFocused, startFocused) {
        if (!isTv) return@LaunchedEffect
        delay(150)
        runCatching { primaryFocus.requestFocus() }
    }
    val displayName = ui.settings.displayName.ifBlank { "ScreenDock" }

    Box(modifier = Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize())

        val header: @Composable () -> Unit = {
            IdleHeader(displayName, statusText, statusColor, failed = failed, stopped = stopped)
        }
        val cards: @Composable (Modifier) -> Unit = { cardModifier ->
            IdleCards(
                ui = ui,
                actions = actions,
                state = IdleCardState(failed, stopped, inCooldown, showNudge, startFocused, cooldownLeftMs, showHelp),
                displayName = displayName,
                primaryFocus = primaryFocus,
                cardModifier = cardModifier,
            )
        }

        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // TVs (960x540 dp) and landscape phones: the stacked layout is taller than the
            // screen and the D-pad can't scroll to non-focusable cards, so go side by side.
            val sideBySide = maxWidth > maxHeight && maxHeight < SIDE_BY_SIDE_MAX_HEIGHT
            if (sideBySide) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 80.dp, bottom = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(40.dp),
                ) {
                    Column(Modifier.weight(0.8f), horizontalAlignment = Alignment.CenterHorizontally) { header() }
                    Column(
                        Modifier.weight(1.2f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { cards(Modifier.fillMaxWidth()) }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 32.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    header()
                    Spacer(Modifier.height(36.dp))
                    cards(Modifier.fillMaxWidth().widthIn(max = CARD_MAX_WIDTH))
                }
            }
        }

        // MUST be composed after the scrollable content: a verticalScroll
        // container hit-tests its full bounds and would otherwise sit ON TOP
        // of these buttons and swallow every tap (buttons appear dead).
        Row(
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassIconButton(
                icon = Icons.Rounded.Wifi,
                contentDescription = stringResource(R.string.cd_troubleshooting),
                onClick = actions.onOpenHelp,
            )
            GlassIconButton(
                icon = Icons.Rounded.Tune,
                contentDescription = stringResource(R.string.cd_settings),
                onClick = actions.onOpenSettings,
                focusRequester = if (!ctaFocused && !startFocused) primaryFocus else null,
            )
        }
    }
}

private val SIDE_BY_SIDE_MAX_HEIGHT = 600.dp

/** Flags that pick which cards [IdleCards] shows. */
private data class IdleCardState(
    val failed: Boolean,
    val stopped: Boolean,
    val inCooldown: Boolean,
    val showNudge: Boolean,
    val startFocused: Boolean,
    val cooldownLeftMs: Long,
    val showHelp: Boolean,
)

@Composable
private fun IdleHeader(displayName: String, statusText: String, statusColor: Color, failed: Boolean, stopped: Boolean) {
    BroadcastHero(rings = !failed && !stopped, dim = failed || stopped)
    Spacer(Modifier.height(20.dp))
    Text(
        text = displayName,
        style = MaterialTheme.typography.displaySmall,
        color = Palette.textPrimary,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        PulsingDot(statusColor, pulse = !failed && !stopped)
        Spacer(Modifier.width(10.dp))
        Text(statusText, style = MaterialTheme.typography.labelLarge, color = statusColor)
    }
}

@Composable
private fun IdleCards(
    ui: IdleUiState,
    actions: IdleActions,
    state: IdleCardState,
    displayName: String,
    primaryFocus: FocusRequester,
    cardModifier: Modifier,
) {
    val qualityNotice by AirPlayService.qualityNotice.collectAsState()
    qualityNotice?.let { reason ->
        QualityNoticeCard(reason, onDismiss = AirPlayService::clearQualityNotice, modifier = cardModifier)
        Spacer(Modifier.height(20.dp))
    }
    when {
        state.inCooldown -> {
            CooldownCard(state.cooldownLeftMs, ui.pro, actions.onBuyPro, primaryFocus, cardModifier)
            Spacer(Modifier.height(20.dp))
        }
        state.showNudge -> {
            UpgradeNudgeCard(ui.pro, actions.onBuyPro, actions.onDismissNudge, primaryFocus, cardModifier)
            Spacer(Modifier.height(20.dp))
        }
    }
    when {
        state.failed -> ErrorCard(cardModifier)
        state.stopped -> StoppedCard(
            onStart = actions.onStartReceiver,
            focusRequester = if (state.startFocused) primaryFocus else null,
            modifier = cardModifier,
        )
        state.showHelp -> ConnectHelpCard(
            deviceName = displayName,
            onMoreFixes = actions.onOpenHelp,
            onDismiss = actions.onDismissConnectHelp,
            modifier = cardModifier,
        )
        else -> ConnectGuideCard(deviceName = displayName, onHowTo = actions.onOpenHowTo, modifier = cardModifier)
    }
    Spacer(Modifier.height(22.dp))
    QualityChips(ui.settings)
    Spacer(Modifier.height(8.dp))
    TextLink(stringResource(R.string.idle_tell_us), onClick = actions.onOpenHelp)
    Text(ui.version, style = MaterialTheme.typography.labelSmall, color = Palette.textTertiary)
}

/** Wall-clock ticker (1 Hz) — only runs while [active]. */
@Composable
private fun rememberNowMs(active: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    return if (active) now else System.currentTimeMillis()
}

/** What the receiver really advertises (after Auto / decoder limits); the settings until it has started. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun QualityChips(settings: AirPlaySettings) {
    val q by AutoQualityStatus.state.collectAsState()
    // Wraps instead of overflowing: up to four chips ("Automatisch", "3392×2400", "60 fps", "H.265").
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (q.advertisedWidth > 0) {
            if (settings.qualityAuto) CapabilityChip(stringResource(R.string.set_quality_auto))
            CapabilityChip("${q.advertisedWidth}×${q.advertisedHeight}")
            CapabilityChip("${q.advertisedFps} fps")
            if (q.h265) CapabilityChip("H.265")
        } else {
            CapabilityChip(resolutionLabel(settings.maxWidth, settings.maxHeight))
            CapabilityChip("${settings.maxFps} fps")
            if (settings.h265Enabled) CapabilityChip("H.265")
        }
    }
}

private fun resolutionLabel(w: Int, h: Int): String = when {
    w == 0 -> "Native"
    h >= 2160 -> "4K"
    h >= 1080 -> "1080p"
    else -> "720p"
}

@Composable
private fun CooldownCard(
    remainingMs: Long,
    pro: ProUiState,
    onBuy: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    GlassCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconBadge(Icons.Rounded.Timer, tint = Palette.warn)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.cooldown_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.textPrimary,
                )
                Text(
                    stringResource(R.string.cooldown_body, CountdownFormatter.format(remainingMs)),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textSecondary,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        ProPurchaseButton(pro = pro, onBuy = onBuy, focusRequester = focusRequester)
    }
}

/** Upgrade nudge shown after a free-tier session hits the time limit. */
@Composable
private fun UpgradeNudgeCard(
    pro: ProUiState,
    onBuy: () -> Unit,
    onDismiss: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    GlassCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.nudge_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.nudge_body, AirPlayService.FREE_SESSION_MINUTES),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textSecondary,
                )
            }
            GlassIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_dismiss),
                onClick = onDismiss,
            )
        }
        Spacer(Modifier.height(14.dp))
        ProPurchaseButton(pro = pro, onBuy = onBuy, focusRequester = focusRequester)
    }
}

/** Shown after the quality was lowered because mirroring showed no picture. */
@Composable
private fun QualityNoticeCard(reason: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val body = when (reason) {
        "h265_off" -> R.string.quality_notice_h265
        "1080p" -> R.string.quality_notice_1080p
        "30fps" -> R.string.quality_notice_30fps
        "720p" -> R.string.quality_notice_720p
        "auto" -> R.string.quality_notice_auto
        else -> R.string.quality_notice_lowest
    }
    GlassCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.quality_notice_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
            }
            GlassIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_dismiss),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun StoppedCard(onStart: () -> Unit, focusRequester: FocusRequester?, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier) {
        Text(
            stringResource(R.string.stopped_title),
            style = MaterialTheme.typography.titleMedium,
            color = Palette.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.stopped_body),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.textSecondary,
        )
        Spacer(Modifier.height(14.dp))
        GradientButton(
            text = stringResource(R.string.action_start_receiver),
            icon = Icons.Rounded.PlayArrow,
            onClick = onStart,
            focusRequester = focusRequester,
        )
    }
}

/** "Swipe down from the top-right… → Screen Mirroring → pick this device." */
@Composable
private fun ConnectGuideCard(deviceName: String, onHowTo: () -> Unit, modifier: Modifier = Modifier) {
    GlassCard(modifier = Modifier.widthIn(max = GUIDE_MAX_WIDTH).then(modifier)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.guide_overline),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.textTertiary,
            )
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GuideStep(
                    number = 1,
                    icon = Icons.Rounded.PhoneIphone,
                    title = stringResource(R.string.guide_step1_title),
                    subtitle = AnnotatedString(stringResource(R.string.guide_step1_body)),
                    modifier = Modifier.weight(1f),
                )
                StepArrow()
                GuideStep(
                    number = 2,
                    icon = Icons.Rounded.ScreenShare,
                    title = stringResource(R.string.guide_step2_title),
                    subtitle = AnnotatedString(stringResource(R.string.guide_step2_body)),
                    modifier = Modifier.weight(1f),
                )
                StepArrow()
                val bold = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.W600).toSpanStyle()
                val pre = stringResource(R.string.guide_step3_pre)
                val post = stringResource(R.string.guide_step3_post)
                GuideStep(
                    number = 3,
                    icon = Icons.Rounded.Cast,
                    title = stringResource(R.string.guide_step3_title),
                    subtitle = buildAnnotatedString {
                        append(pre)
                        withStyle(bold) { append(deviceName) }
                        append(post)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, contentDescription = null, tint = Palette.textTertiary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.guide_same_wifi),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textTertiary,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = stringResource(R.string.howto_open),
                icon = Icons.Rounded.PlayCircle,
                muted = true,
                onClick = onHowTo,
                modifier = Modifier.widthIn(max = 260.dp),
            )
        }
    }
}

private val GUIDE_MAX_WIDTH = 760.dp

/** Small chevron between the numbered steps. */
@Composable
private fun StepArrow() {
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = Palette.textTertiary.copy(alpha = 0.6f),
        modifier = Modifier.padding(top = 14.dp).size(20.dp),
    )
}

/** One centered step: numbered icon badge, title, short text. */
@Composable
private fun GuideStep(
    number: Int,
    icon: ImageVector,
    title: String,
    subtitle: AnnotatedString,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            IconBadge(icon)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 8.dp, y = (-6).dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Palette.accent),
                contentAlignment = Alignment.Center,
            ) {
                Text("$number", style = MaterialTheme.typography.labelSmall, color = Palette.onAccent, fontWeight = FontWeight.W700)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.textPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ErrorCard(modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = Palette.error,
                modifier = Modifier.size(26.dp),
            )
            Column {
                Text(
                    stringResource(R.string.error_core_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.textPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.error_core_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textSecondary,
                )
            }
        }
    }
}
