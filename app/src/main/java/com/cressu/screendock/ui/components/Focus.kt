package com.cressu.screendock.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.cressu.screendock.ui.theme.Palette

/**
 * Visible D-pad / keyboard focus state for custom clickables (which use
 * indication = null): focused element scales up slightly, gets a bright accent
 * border and a soft accent glow.
 *
 * Must be placed BEFORE the `.clickable` / `.selectable` / `.toggleable` in the
 * modifier chain so [onFocusChanged] observes that focus target.
 */
fun Modifier.focusGlow(shape: Shape, focusedScale: Float = 1.05f): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(140),
        label = "focusScale",
    )
    Modifier
        .graphicsLayer { scaleX = scale; scaleY = scale }
        // No elevation shadow: it renders as blocky see-through boxes on some TV GPUs
        // (Xiaomi TV Box). A light accent fill + outline reads well on every device.
        .then(
            if (focused) Modifier
                .background(Palette.accent.copy(alpha = 0.14f), shape)
                .border(2.dp, Palette.accent, shape)
            else Modifier,
        )
        .onFocusChanged { focused = it.isFocused }
}

/**
 * Focus highlight for full-width list rows (settings switches): a soft accent fill and outline
 * drawn [outset] OUTSIDE the row, so the text and switch keep their place and never touch the
 * outline. No shadow: elevation shadows on large rows render as blocky see-through boxes on
 * some TV GPUs (seen on a Xiaomi TV Box).
 */
fun Modifier.focusHighlight(outset: Dp = 12.dp, corner: Dp = 16.dp): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (focused) 1f else 0f, tween(140), label = "focusHighlight")
    Modifier
        .drawBehind {
            if (alpha == 0f) return@drawBehind
            val o = outset.toPx()
            val r = CornerRadius(corner.toPx())
            val topLeft = Offset(-o, -o / 2)
            val area = Size(size.width + 2 * o, size.height + o)
            drawRoundRect(Palette.accent.copy(alpha = 0.14f * alpha), topLeft, area, r)
            drawRoundRect(Palette.accent.copy(alpha = alpha), topLeft, area, r, style = Stroke(2.dp.toPx()))
        }
        .onFocusChanged { focused = it.isFocused }
}
