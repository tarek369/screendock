package com.cressu.screendock.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cressu.screendock.R
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.touch.TouchLinkState
import com.cressu.screendock.ui.components.GlassCard
import com.cressu.screendock.ui.components.GlassIconButton
import com.cressu.screendock.ui.components.GradientButton
import com.cressu.screendock.ui.theme.Palette
import kotlinx.coroutines.delay

/** Which touch-control message to show over the mirrored Mac (pure, unit-tested). */
object MacTouchHints {
    enum class Kind { PRO, INSTALL, PAIRING, ACCESSIBILITY, DENIED, READY, UPDATE }

    /** Messages that stay up by themselves (no touch needed). */
    val persistent = setOf(Kind.PAIRING, Kind.ACCESSIBILITY, Kind.UPDATE)

    fun kind(senderIsMac: Boolean, pro: Boolean, link: TouchLinkState): Kind? = when {
        !senderIsMac -> null
        !pro -> Kind.PRO
        link is TouchLinkState.Pairing -> Kind.PAIRING
        link is TouchLinkState.Ready && !link.accessibilityOk -> Kind.ACCESSIBILITY
        link is TouchLinkState.Ready -> Kind.READY
        link is TouchLinkState.Denied -> Kind.DENIED
        link is TouchLinkState.HelperOutdated -> Kind.UPDATE
        link is TouchLinkState.NoHelper -> Kind.INSTALL
        else -> null
    }
}

/**
 * Touch control status over a mirrored Mac: "this is Pro" (free users, when they touch),
 * "install the Mac helper", the pairing code, missing Accessibility permission, and a short
 * "touch control on". Non-blocking; the user can close it, and it never repeats on every tap.
 */
@Composable
fun MacTouchHint(touched: Int, onBuyPro: () -> Unit, modifier: Modifier = Modifier) {
    if (LocalIsTv.current) return // no touchscreen: touch control does not apply
    val isMac by AirPlayService.senderIsMac.collectAsState()
    val pro by AirPlayService.proUnlocked.collectAsState()
    val link by AirPlayService.touchLinkState.collectAsState()
    val kind = MacTouchHints.kind(isMac, pro || com.cressu.screendock.BuildConfig.TOUCH_DEV_UNLOCK, link)

    var visible by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(emptySet<MacTouchHints.Kind>()) }
    // Touch-triggered messages: show on a touch, hide after a few seconds; never after a close.
    LaunchedEffect(touched) {
        if (touched == 0 || kind == null || kind in dismissed || kind in MacTouchHints.persistent) return@LaunchedEffect
        if (kind == MacTouchHints.Kind.READY) return@LaunchedEffect
        visible = true
        delay(TOUCH_HINT_MS)
        visible = false
    }
    // "Touch control on": once, briefly, when the link becomes ready.
    LaunchedEffect(kind) {
        if (kind == MacTouchHints.Kind.READY) {
            visible = true
            delay(READY_HINT_MS)
            visible = false
        }
    }
    val show = kind != null && kind !in dismissed && (visible || kind in MacTouchHints.persistent)

    AnimatedVisibility(visible = show, modifier = modifier, enter = fadeIn(tween(200)), exit = fadeOut(tween(300))) {
        val k = kind ?: return@AnimatedVisibility
        GlassCard(modifier = Modifier.widthIn(max = 560.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.TouchApp, contentDescription = null, tint = Palette.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when (k) {
                            MacTouchHints.Kind.PRO -> stringResource(R.string.touch_hint_pro)
                            MacTouchHints.Kind.INSTALL -> stringResource(R.string.touch_hint_install)
                            MacTouchHints.Kind.PAIRING -> stringResource(
                                R.string.touch_hint_pairing,
                                (link as? TouchLinkState.Pairing)?.code?.chunked(3)?.joinToString(" ") ?: "",
                            )
                            MacTouchHints.Kind.ACCESSIBILITY -> stringResource(R.string.touch_hint_accessibility)
                            MacTouchHints.Kind.DENIED -> stringResource(R.string.touch_hint_denied)
                            MacTouchHints.Kind.UPDATE -> stringResource(R.string.touch_hint_update)
                            MacTouchHints.Kind.READY -> stringResource(
                                R.string.touch_hint_ready, (link as? TouchLinkState.Ready)?.macName ?: "Mac",
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.textPrimary,
                    )
                    if (k == MacTouchHints.Kind.PRO) {
                        Spacer(Modifier.height(10.dp))
                        GradientButton(text = stringResource(R.string.touch_hint_get_pro), onClick = onBuyPro)
                    }
                }
                if (k != MacTouchHints.Kind.PAIRING) {
                    GlassIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_dismiss),
                        onClick = { dismissed = dismissed + k; visible = false },
                    )
                }
            }
        }
    }
}

private const val TOUCH_HINT_MS = 7_000L
private const val READY_HINT_MS = 3_000L
