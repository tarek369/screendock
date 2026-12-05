package com.cressu.screendock.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cressu.screendock.R
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.service.EndingSoonPolicy
import com.cressu.screendock.ui.components.GlassCard
import com.cressu.screendock.ui.components.GlassIconButton
import com.cressu.screendock.ui.theme.Palette
import kotlinx.coroutines.delay

/**
 * "Free mirroring ends in 0:59" over a free mirroring/video session, with the Pro button
 * focused so one press of OK on a TV remote buys. Back or × closes it; buying keeps the
 * session going (the limiter stops counting once Pro is active).
 */
@Composable
fun FreeTimeWarning(pro: ProUiState, onBuyPro: () -> Unit, modifier: Modifier = Modifier) {
    val endsAt by AirPlayService.freeEndsAtMs.collectAsState()
    var dismissedFor by remember { mutableLongStateOf(0L) }
    val show = endsAt > 0L && !pro.unlocked && dismissedFor != endsAt

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(show) {
        while (show) {
            now = System.currentTimeMillis()
            delay(TICK_MS)
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        delay(FOCUS_DELAY_MS) // let the card compose before moving focus to it
        runCatching { focus.requestFocus() }
    }
    BackHandler(enabled = show) { dismissedFor = endsAt }

    AnimatedVisibility(visible = show, modifier = modifier, enter = fadeIn(tween(250)), exit = fadeOut(tween(300))) {
        GlassCard(modifier = Modifier.widthIn(max = 560.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Timer, contentDescription = null, tint = Palette.warn)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.free_ending_title, EndingSoonPolicy.countdown(endsAt - now)),
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.textPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.free_ending_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.textSecondary,
                    )
                }
                GlassIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_dismiss),
                    onClick = { dismissedFor = endsAt },
                )
            }
            Spacer(Modifier.height(12.dp))
            ProPurchaseButton(pro = pro, onBuy = onBuyPro, focusRequester = focus)
        }
    }
}

private const val TICK_MS = 500L
private const val FOCUS_DELAY_MS = 300L
