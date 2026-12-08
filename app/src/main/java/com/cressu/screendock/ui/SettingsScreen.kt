package com.cressu.screendock.ui

import com.cressu.screendock.touch.TouchLinkState
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import com.cressu.screendock.service.ReceiverState
import com.cressu.screendock.settings.SettingsApply
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cressu.screendock.ui.components.dpadScrollable
import com.cressu.screendock.R
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.service.SessionLimiter
import com.cressu.screendock.settings.AirPlaySettings
import com.cressu.screendock.settings.PinMode
import com.cressu.screendock.settings.SettingsRepository
import com.cressu.screendock.ui.components.AuroraBackground
import com.cressu.screendock.ui.components.GlassIconButton
import com.cressu.screendock.ui.components.GradientButton
import com.cressu.screendock.ui.components.Segment
import com.cressu.screendock.ui.components.SegmentedControl
import com.cressu.screendock.ui.components.SettingsCard
import com.cressu.screendock.ui.components.Spacer16
import com.cressu.screendock.ui.components.Spacer8
import com.cressu.screendock.ui.components.SwitchRow
import com.cressu.screendock.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Settings screen. Every edit is saved automatically (debounced) and most take effect live.
 * The few that the running receiver only reads at start ([SettingsApply.needsRestart]) are
 * applied by a receiver restart when the user leaves Settings, unless a sender is connected:
 * then a bar pinned to the bottom offers "Restart now" so nobody is disconnected by surprise.
 */
@Composable
fun SettingsScreen(
    repo: SettingsRepository,
    pro: ProUiState,
    onApply: () -> Unit,
    onBack: () -> Unit,
    onBuyPro: () -> Unit,
    onOpenTroubleshooting: () -> Unit,
    onToggleReceiver: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var settings by remember { mutableStateOf(AirPlaySettings()) }
    /** What the running receiver was started with (null until loaded). */
    var running by remember { mutableStateOf<AirPlaySettings?>(null) }
    var lastSaved by remember { mutableStateOf<AirPlaySettings?>(null) }
    val receiverEnabled by AirPlayService.receiverEnabled.collectAsState()
    val receiverState by AirPlayService.state.collectAsState()

    LaunchedEffect(Unit) {
        val loaded = repo.current()
        settings = loaded
        running = loaded
        lastSaved = loaded
    }
    val pinOk = settings.pinMode != PinMode.FIXED || PinValidator.isValidFixedPin(settings.fixedPin)
    val restartNeeded = running?.let { SettingsApply.needsRestart(it, settings) } == true
    val connected = receiverState == ReceiverState.CONNECTED

    // Auto-save: debounced so typing a name does not write on every key.
    LaunchedEffect(settings, pinOk) {
        if (lastSaved == null || settings == lastSaved || !pinOk) return@LaunchedEffect
        delay(AUTO_SAVE_DEBOUNCE_MS)
        persist(repo, settings)
        lastSaved = settings
    }

    fun restartNow() {
        scope.launch {
            persist(repo, settings)
            onApply()
        }
    }

    fun leave() {
        scope.launch {
            if (pinOk && settings != lastSaved) persist(repo, settings)
            if (restartNeeded && pinOk && receiverEnabled && !connected) onApply() else onBack()
        }
    }
    BackHandler { leave() }

    val backFocus = remember { FocusRequester() }
    val isTv = LocalIsTv.current
    LaunchedEffect(isTv) {
        if (isTv) { delay(150); runCatching { backFocus.requestFocus() } }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize())

        val scroll = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding()
                .dpadScrollable(scroll)
                .verticalScroll(scroll),
        ) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            onClick = { leave() },
                            focusRequester = backFocus,
                        )
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(
                                stringResource(R.string.set_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = Palette.textPrimary,
                            )
                            Text(
                                stringResource(R.string.set_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.textTertiary,
                            )
                        }
                    }

                    ProCard(pro = pro, onBuy = onBuyPro)

                    ReceiverCard(
                        settings = settings,
                        receiverEnabled = receiverEnabled,
                        onChange = { settings = it },
                        onToggleReceiver = onToggleReceiver,
                    )

                    DisplayCard(
                        scaleMode = ScaleModes.parse(settings.scaleMode),
                        onSelect = { mode ->
                            // Live: persist + apply to the running renderer; not part of "dirty".
                            AirPlayService.videoRenderer?.scaleMode = mode
                            settings = settings.copy(scaleMode = mode.name)
                            lastSaved = lastSaved?.copy(scaleMode = mode.name)
                            scope.launch { repo.updateScaleMode(mode.name) }
                        },
                    )

                    VideoQualityCard(settings = settings, onChange = { settings = it })

                    MediaCard(settings = settings, onChange = { settings = it })

                    if (!LocalIsTv.current) TouchControlCard(proUnlocked = pro.unlocked)

                    CodecsCard(settings = settings, onChange = { settings = it })

                    SecurityCard(settings = settings, onChange = { settings = it })

                    SettingsCard(title = stringResource(R.string.ts_title), icon = Icons.Rounded.Wifi) {
                        Text(
                            stringResource(R.string.ts_entry_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textSecondary,
                        )
                        Spacer16()
                        GradientButton(
                            text = stringResource(R.string.ts_entry_button),
                            icon = Icons.Rounded.Wifi,
                            muted = true,
                            onClick = onOpenTroubleshooting,
                        )
                    }

                    SettingsCard(title = stringResource(R.string.rate_title), icon = Icons.Rounded.ThumbUp) {
                        Text(
                            stringResource(R.string.rate_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textSecondary,
                        )
                        Spacer16()
                        GradientButton(
                            text = stringResource(R.string.rate_button),
                            icon = Icons.Rounded.ThumbUp,
                            muted = true,
                            onClick = { openStoreListing(context) },
                        )
                    }

                    // Room so the pinned restart bar never covers the last card.
                    Spacer(Modifier.height(if (restartNeeded || !pinOk) 96.dp else 8.dp))
                }
            }
        }

        // Pinned bar (composed after the scroll container so it receives taps).
        if (restartNeeded || !pinOk) {
            RestartBar(
                pinOk = pinOk,
                connected = connected,
                onRestart = ::restartNow,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

private const val AUTO_SAVE_DEBOUNCE_MS = 400L

/** Touch control for a mirrored Mac: what it is, Pro, link status, gesture guide. */
@Composable
private fun TouchControlCard(proUnlocked: Boolean) {
    val link by AirPlayService.touchLinkState.collectAsState()
    var guideOpen by remember { mutableStateOf(false) }
    SettingsCard(title = stringResource(R.string.touchcard_title), icon = Icons.Rounded.TouchApp) {
        Text(stringResource(R.string.touchcard_body), style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
        Spacer(Modifier.height(8.dp))
        val status = when {
            !proUnlocked -> stringResource(R.string.touchcard_pro)
            link is TouchLinkState.Ready -> stringResource(R.string.touchcard_status_ready, (link as TouchLinkState.Ready).macName)
            else -> stringResource(R.string.touchcard_status_off)
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (link is TouchLinkState.Ready) Palette.ready else Palette.textTertiary)
        Spacer16()
        GradientButton(
            text = stringResource(R.string.touchcard_gestures),
            icon = Icons.Rounded.TouchApp,
            muted = true,
            onClick = { guideOpen = true },
        )
    }
    if (guideOpen) TouchGuideDialog(onDismiss = { guideOpen = false })
}

@Composable
private fun RestartBar(pinOk: Boolean, connected: Boolean, onRestart: () -> Unit, modifier: Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Palette.bgRaised.copy(alpha = 0.96f))
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(
                    when {
                        !pinOk -> R.string.pin_field_error
                        connected -> R.string.set_restart_bar_connected
                        else -> R.string.set_restart_bar
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (!pinOk) Palette.error else Palette.textSecondary,
                modifier = Modifier.weight(1f),
            )
            if (pinOk) {
                GradientButton(
                    text = stringResource(R.string.set_restart_now),
                    icon = Icons.Rounded.Cast,
                    onClick = onRestart,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            }
        }
    }
}

private suspend fun persist(repo: SettingsRepository, s: AirPlaySettings) {
    repo.updateDisplayName(s.displayName.ifBlank { "ScreenDock" })
    repo.updateResolution(s.maxWidth, s.maxHeight)
    repo.updateFps(s.maxFps)
    repo.updateH265(s.h265Enabled)
    repo.updatePinMode(s.pinMode)
    repo.updateFixedPin(s.fixedPin)
    repo.updateAskBeforeAllow(s.askBeforeAllow)
    repo.updateAutoStartOnBoot(s.autoStartOnBoot)
    repo.updateAutoOpenOnConnect(s.autoOpenOnConnect)
    repo.updateReturnToPreviousApp(s.returnToPreviousApp)
    repo.updateHlsEnabled(s.hlsEnabled)
    repo.updateKeepScreenOnAudio(s.keepScreenOnAudio)
    repo.updateLowLatencyAudio(s.lowLatencyAudio)
    repo.updateAudioCushionMs(s.audioCushionMs)
    repo.updateSyncSenderVolume(s.syncSenderVolume)
    repo.updateResponsiveMirroring(s.responsiveMirroring)
}

@Composable
private fun ProCard(pro: ProUiState, onBuy: () -> Unit) {
    SettingsCard(title = stringResource(R.string.pro_card_title), icon = Icons.Rounded.Star) {
        if (pro.unlocked) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = Palette.ready,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.pro_unlocked),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.textPrimary,
                )
            }
        } else {
            Text(
                stringResource(
                    R.string.pro_card_body,
                    AirPlayService.FREE_SESSION_MINUTES,
                    (SessionLimiter.DEFAULT_COOLDOWN_MS / 60_000L).toInt(),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.textSecondary,
            )
            Spacer16()
            ProPurchaseButton(pro = pro, onBuy = onBuy)
        }
    }
}

@Composable
private fun VideoQualityCard(settings: AirPlaySettings, onChange: (AirPlaySettings) -> Unit) {
    SettingsCard(title = stringResource(R.string.set_card_quality), icon = Icons.Rounded.Tv) {
        Text(stringResource(R.string.set_max_res), style = MaterialTheme.typography.labelMedium, color = Palette.textSecondary)
        Spacer8()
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
        Spacer8()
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
    }
}

@Composable
private fun CodecsCard(settings: AirPlaySettings, onChange: (AirPlaySettings) -> Unit) {
    SettingsCard(title = stringResource(R.string.set_card_codecs), icon = Icons.Rounded.Memory) {
        SwitchRow(
            title = "H.265 / HEVC",
            description = stringResource(R.string.set_h265_desc),
            checked = settings.h265Enabled,
            onCheckedChange = { onChange(settings.copy(h265Enabled = it)) },
        )
    }
}
