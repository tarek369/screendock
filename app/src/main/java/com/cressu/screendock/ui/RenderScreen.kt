package com.cressu.screendock.ui

import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import com.cressu.screendock.touch.TouchLinkState
import androidx.compose.material.icons.rounded.Keyboard
import com.cressu.screendock.touch.GestureInterpreter
import androidx.compose.ui.platform.LocalContext
import com.cressu.screendock.ui.components.GradientButton
import com.cressu.screendock.ui.components.GlassCard
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.Settings
import android.util.Log
import android.view.KeyEvent as AndroidKeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.cressu.screendock.R
import com.cressu.screendock.bridge.NativeBridge
import com.cressu.screendock.renderer.ScaleMode
import com.cressu.screendock.renderer.VideoRenderer
import com.cressu.screendock.renderer.VideoSize
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.settings.SettingsRepository
import com.cressu.screendock.ui.components.StatusChip
import com.cressu.screendock.ui.components.focusGlow
import com.cressu.screendock.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val CHIP_VISIBLE_MS = 3_500L
private const val RENDERER_POLL_MS = 100L

/**
 * Mirroring screen. A SurfaceView whose Surface is forwarded to the service's
 * VideoRenderer (VideoPipeline decodes to its own OES texture and blits onto
 * it). A transparent overlay forwards touches to the sender and — on a plain
 * tap — reveals a small auto-hiding chip that cycles Fit / Fill / Stretch.
 */
@Composable
fun RenderScreen(
    repo: SettingsRepository,
    savedScaleMode: String,
    onOpenSettings: () -> Unit = {},
    onBuyPro: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(ScaleModes.parse(savedScaleMode)) }

    // The renderer can be (re)created after this screen composes; wait for it.
    var renderer by remember { mutableStateOf(AirPlayService.videoRenderer) }
    LaunchedEffect(Unit) {
        while (true) {
            val current = AirPlayService.videoRenderer
            if (current !== renderer) renderer = current
            delay(RENDERER_POLL_MS)
        }
    }
    var surface by remember { mutableStateOf<Surface?>(null) }
    LaunchedEffect(renderer, surface) {
        // Hand the Surface to whichever renderer is current, even if it appeared late.
        renderer?.setSurface(surface)
    }
    LaunchedEffect(renderer, mode) { renderer?.scaleMode = mode }

    val sizeFlow = remember(renderer) { renderer?.videoSize ?: MutableStateFlow(VideoSize.UNKNOWN) }
    val videoSize by sizeFlow.collectAsState()

    var chipNonce by remember { mutableIntStateOf(0) }
    var chipVisible by remember { mutableStateOf(false) }
    LaunchedEffect(chipNonce) {
        if (chipNonce == 0) return@LaunchedEffect
        chipVisible = true
        delay(CHIP_VISIBLE_MS)
        chipVisible = false
    }

    val isTv = LocalIsTv.current
    val pip = LocalPip.current
    val inPip = pip?.isInPip == true
    val rootFocus = remember { FocusRequester() }
    val chipFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }
    LaunchedEffect(chipVisible, isTv) {
        if (!isTv) return@LaunchedEffect
        runCatching { if (chipVisible) chipFocus.requestFocus() else rootFocus.requestFocus() }
    }

    val cycle = {
        val next = ScaleModes.next(mode)
        mode = next
        renderer?.scaleMode = next
        chipNonce++ // keep the chip up after interaction
        scope.launch { repo.updateScaleMode(next.name) }
        Unit
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(rootFocus)
            .onKeyEvent { e ->
                // D-pad / remote: any navigation key reveals the quick controls.
                val isNav = e.key.nativeKeyCode in NAV_KEYS
                if (e.type == KeyEventType.KeyDown && isNav) {
                    chipNonce++
                    true
                } else false
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) { surface = holder.surface }
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surface = null
                            // Immediate (not via the effect): the Surface is invalid as of now.
                            AirPlayService.videoRenderer?.setSurface(null)
                        }
                    })
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        // In picture-in-picture only the bare video surface is shown: no touch
        // forwarding (the window is tiny), chips or buttons.
        if (!inPip) {
            var gestureNonce by remember { mutableIntStateOf(0) }
            TouchForwardOverlay(
                mode = mode,
                videoAspect = videoSize.aspect,
                onTap = { chipNonce++ },
                onGesture = { gestureNonce++ },
                modifier = Modifier.fillMaxSize(),
            )
            MacTouchHint(
                touched = gestureNonce,
                onBuyPro = onBuyPro,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp, start = 80.dp, end = 80.dp),
            )
            ConnectedChip()
            // Composed AFTER the overlay so it sits on top and wins hit-testing —
            // taps on the chip never reach the touch-forward layer.
            ScaleChip(
                visible = chipVisible,
                mode = mode,
                onClick = cycle,
                focusRequester = chipFocus,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp),
            )
            val noPicture by AirPlayService.noPictureHint.collectAsState()
            var hintDismissed by remember { mutableStateOf(false) }
            if (noPicture && !hintDismissed) {
                NoPictureCard(
                    onLower = { AirPlayService.lowerQuality(context) },
                    onDismiss = { hintDismissed = true },
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
            val touchLink by AirPlayService.touchLinkState.collectAsState()
            var keyboardOpen by remember { mutableStateOf(false) }
            val linkReady = touchLink is TouchLinkState.Ready
            if (keyboardOpen && linkReady) {
                MacKeyboardBar(onClose = { keyboardOpen = false }, modifier = Modifier.align(Alignment.BottomCenter))
            }
            var guideOpen by remember { mutableStateOf(false) }
            LaunchedEffect(linkReady) {
                if (linkReady && !TouchGuidePrefs.seen(context)) {
                    TouchGuidePrefs.markSeen(context)
                    guideOpen = true
                }
            }
            if (guideOpen) TouchGuideDialog(onDismiss = { guideOpen = false })
            OverlayButton(
                visible = chipVisible && linkReady && !keyboardOpen,
                label = stringResource(R.string.cd_gestures),
                onClick = { guideOpen = true },
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 16.dp, start = 136.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = null, tint = Palette.textPrimary, modifier = Modifier.size(22.dp))
            }
            OverlayButton(
                visible = chipVisible && linkReady && !keyboardOpen,
                label = stringResource(R.string.cd_mac_keyboard),
                onClick = { keyboardOpen = true },
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 16.dp, start = 76.dp),
            ) {
                Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = Palette.textPrimary, modifier = Modifier.size(22.dp))
            }
            OverlayButton(
                visible = chipVisible,
                label = stringResource(R.string.cd_settings_mirroring),
                onClick = onOpenSettings,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 16.dp, start = 16.dp),
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = null, tint = Palette.textPrimary, modifier = Modifier.size(22.dp))
            }
            if (pip != null && pip.supported && !isTv) {
                PipButton(
                    visible = chipVisible,
                    onClick = { pip.enterPip() },
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 16.dp, end = 16.dp),
                )
            }
        }
    }
}

private val NAV_KEYS = setOf(
    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
    AndroidKeyEvent.KEYCODE_DPAD_UP,
    AndroidKeyEvent.KEYCODE_DPAD_DOWN,
    AndroidKeyEvent.KEYCODE_DPAD_LEFT,
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
    AndroidKeyEvent.KEYCODE_ENTER,
    AndroidKeyEvent.KEYCODE_MENU,
)

@Composable
private fun scaleLabel(mode: ScaleMode): String = when (mode) {
    ScaleMode.FIT -> stringResource(R.string.scale_fit)
    ScaleMode.FILL -> stringResource(R.string.scale_fill)
    ScaleMode.STRETCH -> stringResource(R.string.scale_stretch)
}

@Composable
private fun ScaleChip(
    visible: Boolean,
    mode: ScaleMode,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(350)),
    ) {
        val label = scaleLabel(mode)
        val description = stringResource(R.string.cd_scale_mode, label)
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .focusRequester(focusRequester)
                .focusGlow(CircleShape)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .border(1.dp, Palette.white.copy(alpha = 0.18f), CircleShape)
                .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.AspectRatio, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = Palette.textPrimary)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.scale_tap_to_change), style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
        }
    }
}

/** Manual picture-in-picture entry; shares the auto-hiding chip's visibility. */
@Composable
private fun PipButton(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OverlayButton(visible = visible, label = stringResource(R.string.cd_pip), onClick = onClick, modifier = modifier) {
        Icon(
            painterResource(R.drawable.ic_pip),
            contentDescription = null,
            tint = Palette.textPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Mirroring connected but nothing shown yet: offer to lower the requested quality. */
@Composable
private fun NoPictureCard(onLower: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier.widthIn(max = 460.dp)) {
        Text(stringResource(R.string.no_picture_title), style = MaterialTheme.typography.titleMedium, color = Palette.textPrimary)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.no_picture_body), style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            GradientButton(text = stringResource(R.string.no_picture_lower), onClick = onLower, modifier = Modifier.weight(1f))
            GradientButton(text = stringResource(R.string.cd_dismiss), onClick = onDismiss, muted = true, modifier = Modifier.weight(1f))
        }
    }
}

/** Round, tap-revealed button over the mirrored picture (settings, picture-in-picture). */
@Composable
private fun OverlayButton(
    visible: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(visible = visible, modifier = modifier, enter = fadeIn(tween(200)), exit = fadeOut(tween(350))) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .border(1.dp, Palette.white.copy(alpha = 0.18f), CircleShape)
                .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

/** Brief confirmation when a session starts; fades away to pure video. */
@Composable
private fun ConnectedChip() {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(2400)
        visible = false
    }
    // Non-interactive full-size layer (no pointer input → hit test falls
    // through to the touch-forward overlay underneath).
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp),
            enter = fadeIn(tween(300)) + expandVertically(tween(300)),
            exit = fadeOut(tween(500)) + shrinkVertically(tween(400)),
        ) {
            StatusChip(text = stringResource(R.string.mirroring_active), color = Palette.ready, pulse = false)
        }
    }
}

/**
 * Transparent gesture layer over the mirrored video. Fingers become Mac input through
 * [GestureInterpreter] (tap = click, drag, two-finger scroll / right-click) and go to the
 * ScreenDock Touch helper when it is connected ([AirPlayService.sendMacTouch]). A plain tap also
 * reveals the quick controls via [onTap]; [onGesture] fires for any touch (hints). Events are
 * observed on the Initial pass and never consumed, so nothing here blocks other layers.
 */
@Composable
private fun TouchForwardOverlay(
    mode: ScaleMode,
    videoAspect: Float,
    onTap: () -> Unit,
    onGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewW by remember { mutableStateOf(0) }
    var viewH by remember { mutableStateOf(0) }
    val currentMode by rememberUpdatedState(mode)
    val currentAspect by rememberUpdatedState(videoAspect)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnGesture by rememberUpdatedState(onGesture)
    val slop = LocalViewConfiguration.current.touchSlop

    Box(
        modifier = modifier
            .onSizeChanged { s -> viewW = s.width; viewH = s.height }
            .pointerInput(slop) {
                awaitEachGesture {
                    val gi = GestureInterpreter(slop) { x, y ->
                        TouchMapper.normalize(x, y, viewW, viewH, currentMode, currentAspect)
                    }
                    fun emit(r: GestureInterpreter.Result) {
                        r.events.forEach(AirPlayService::sendMacTouch)
                        if (r.tap) currentOnTap()
                    }
                    val first = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                    currentOnGesture()
                    emit(gi.down(first.position.x, first.position.y, first.uptimeMillis, 1, first.position.x, first.position.y))
                    var fingers = 1
                    try {
                        while (true) {
                            val ev = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val pressed = ev.changes.filter { it.pressed }
                            val cx = if (pressed.isEmpty()) 0f else pressed.map { it.position.x }.average().toFloat()
                            val cy = if (pressed.isEmpty()) 0f else pressed.map { it.position.y }.average().toFloat()
                            if (pressed.size > fingers) {
                                val d = ev.changes.first { it.pressed && !it.previousPressed }
                                emit(gi.down(d.position.x, d.position.y, d.uptimeMillis, pressed.size, cx, cy))
                            }
                            ev.changes.filter { !it.pressed && it.previousPressed }.forEach { u ->
                                emit(gi.up(u.position.x, u.position.y, u.uptimeMillis, pressed.size))
                            }
                            if (pressed.isEmpty()) break
                            val lead = pressed.first()
                            emit(gi.move(lead.position.x, lead.position.y, pressed.size, cx, cy))
                            fingers = pressed.size
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        emit(gi.cancel())
                        throw e
                    }
                }
            },
    )
}
