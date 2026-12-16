package com.cressu.screendock.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cressu.screendock.R
import com.cressu.screendock.ui.components.GlassCard
import com.cressu.screendock.ui.components.GradientButton
import com.cressu.screendock.ui.theme.Palette

/** Gestures for controlling a Mac, each with a small sketch. */
private enum class Gesture(val title: Int, val body: Int) {
    TAP(R.string.gesture_tap, R.string.gesture_tap_body),
    DOUBLE(R.string.gesture_double, R.string.gesture_double_body),
    DRAG(R.string.gesture_drag, R.string.gesture_drag_body),
    SCROLL(R.string.gesture_scroll, R.string.gesture_scroll_body),
    RIGHT(R.string.gesture_right, R.string.gesture_right_body),
    KEYBOARD(R.string.gesture_keyboard, R.string.gesture_keyboard_body),
}

/** "Seen the gesture guide" flag: it opens by itself once, the first time touch control connects. */
object TouchGuidePrefs {
    private const val PREFS = "ui_state"
    private const val KEY = "touch_guide_seen"
    fun seen(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun markSeen(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
}

/** Dialog with the six gestures (2 or 3 per row) and "Got it". */
@Composable
fun TouchGuideDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Solid backing: the glass alone is see-through, so whatever is behind the dialog
        // (settings text, the mirrored screen) showed through the gestures.
        GlassCard(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 760.dp)
                .background(Palette.bgRaised, RoundedCornerShape(24.dp)),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.gesture_title), style = MaterialTheme.typography.titleLarge, color = Palette.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.gesture_subtitle), style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
                Spacer(Modifier.height(16.dp))
                Gesture.entries.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { g -> GestureTile(g, Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                GradientButton(text = stringResource(R.string.gesture_got_it), onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun GestureTile(g: Gesture, modifier: Modifier) {
    val title = stringResource(g.title)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.4f).semantics { contentDescription = title }) { drawGesture(g) }
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = Palette.textPrimary)
        Text(stringResource(g.body), style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
    }
}

private val Frame = Color(0x26FFFFFF)

private fun DrawScope.drawGesture(g: Gesture) {
    drawRoundRect(Frame, Offset.Zero, size, CornerRadius(18f))
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension * 0.09f
    val accent = Palette.accent
    when (g) {
        Gesture.TAP -> { ring(c, r * 2f); finger(c, r) }
        Gesture.DOUBLE -> { ring(c, r * 1.8f); ring(c, r * 2.6f); finger(c, r) }
        Gesture.DRAG -> {
            val a = Offset(size.width * 0.28f, size.height * 0.62f)
            val b = Offset(size.width * 0.72f, size.height * 0.38f)
            drawLine(accent.copy(alpha = 0.6f), a, b, strokeWidth = 5f, cap = StrokeCap.Round)
            arrow(b, a)
            finger(a, r)
        }
        Gesture.SCROLL -> {
            val l = Offset(c.x - r * 1.4f, c.y + r)
            val rr = Offset(c.x + r * 1.4f, c.y + r)
            listOf(l, rr).forEach { p ->
                val top = Offset(p.x, size.height * 0.18f)
                drawLine(accent.copy(alpha = 0.6f), p, top, strokeWidth = 5f, cap = StrokeCap.Round)
                arrow(top, p)
                finger(p, r)
            }
        }
        Gesture.RIGHT -> {
            val l = Offset(c.x - r * 1.4f, c.y)
            val rr = Offset(c.x + r * 1.4f, c.y)
            ring(c, r * 3f)
            finger(l, r); finger(rr, r)
        }
        Gesture.KEYBOARD -> {
            val w = size.width * 0.6f
            val h = size.height * 0.42f
            val tl = Offset(c.x - w / 2, c.y - h / 2)
            drawRoundRect(accent, tl, Size(w, h), CornerRadius(10f), style = Stroke(4f))
            for (row in 0 until 3) for (col in 0 until 6) {
                val kx = tl.x + 10f + col * (w - 20f) / 6f
                val ky = tl.y + 10f + row * (h - 20f) / 3.6f
                drawRoundRect(accent.copy(alpha = 0.45f), Offset(kx, ky), Size((w - 20f) / 6f - 6f, (h - 20f) / 3.6f - 6f), CornerRadius(3f))
            }
        }
    }
}

private fun DrawScope.finger(p: Offset, r: Float) {
    drawCircle(Palette.accent.copy(alpha = 0.25f), radius = r * 1.6f, center = p)
    drawCircle(Palette.accent, radius = r, center = p)
}

private fun DrawScope.ring(p: Offset, r: Float) =
    drawCircle(Palette.accent.copy(alpha = 0.5f), radius = r, center = p, style = Stroke(3f))

/** Arrow head at [tip], pointing away from [from]. */
private fun DrawScope.arrow(tip: Offset, from: Offset) {
    val dx = tip.x - from.x
    val dy = tip.y - from.y
    val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
    val ux = dx / len
    val uy = dy / len
    val s = 16f
    val p = Path().apply {
        moveTo(tip.x - ux * s - uy * s * 0.7f, tip.y - uy * s + ux * s * 0.7f)
        lineTo(tip.x, tip.y)
        lineTo(tip.x - ux * s + uy * s * 0.7f, tip.y - uy * s - ux * s * 0.7f)
    }
    drawPath(p, Palette.accent, style = Stroke(5f, cap = StrokeCap.Round))
}
