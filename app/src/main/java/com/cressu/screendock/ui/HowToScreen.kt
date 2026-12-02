package com.cressu.screendock.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cressu.screendock.R
import com.cressu.screendock.ui.components.AuroraBackground
import com.cressu.screendock.ui.components.GlassCard
import com.cressu.screendock.ui.components.GlassIconButton
import com.cressu.screendock.ui.components.Segment
import com.cressu.screendock.ui.components.SegmentedControl
import com.cressu.screendock.ui.theme.Palette

/** Which sender the how-to explains. */
enum class HowToDevice { IPHONE, MAC, TOUCH }

/** One illustrated step: a sketch, a title and a line of text. */
private data class HowToStep(val sketch: Sketch, val title: Int, val body: Int)

private enum class Sketch { PHONE_SWIPE, PHONE_TILE, PHONE_PICK, MAC_MENUBAR, MAC_TILE, MAC_PICK, MAC_HELPER, MAC_ACCESS, MAC_ALLOW }

private val STEPS = mapOf(
    HowToDevice.IPHONE to listOf(
        HowToStep(Sketch.PHONE_SWIPE, R.string.howto_iphone_1_title, R.string.howto_iphone_1_body),
        HowToStep(Sketch.PHONE_TILE, R.string.howto_iphone_2_title, R.string.howto_iphone_2_body),
        HowToStep(Sketch.PHONE_PICK, R.string.howto_iphone_3_title, R.string.howto_pick_body),
    ),
    HowToDevice.MAC to listOf(
        HowToStep(Sketch.MAC_MENUBAR, R.string.howto_mac_1_title, R.string.howto_mac_1_body),
        HowToStep(Sketch.MAC_TILE, R.string.howto_mac_2_title, R.string.howto_mac_2_body),
        HowToStep(Sketch.MAC_PICK, R.string.howto_mac_3_title, R.string.howto_pick_body),
    ),
    HowToDevice.TOUCH to listOf(
        HowToStep(Sketch.MAC_HELPER, R.string.howto_touch_1_title, R.string.howto_touch_1_body),
        HowToStep(Sketch.MAC_ACCESS, R.string.howto_touch_2_title, R.string.howto_touch_2_body),
        HowToStep(Sketch.MAC_ALLOW, R.string.howto_touch_3_title, R.string.howto_touch_3_body),
    ),
)

/**
 * "How to connect": three sketched steps for iPhone/iPad and for Mac. The sketches are drawn
 * here (no Apple artwork or logos): a phone or menu bar, the Screen Mirroring tile, the list.
 */
@Composable
fun HowToScreen(deviceName: String, onBack: () -> Unit) {
    var device by rememberSaveable { mutableStateOf(HowToDevice.IPHONE) }
    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        onClick = onBack,
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(R.string.howto_title), style = MaterialTheme.typography.titleLarge, color = Palette.textPrimary)
                }
                Spacer(Modifier.height(18.dp))
                SegmentedControl(
                    selected = device,
                    segments = listOf(
                        Segment(HowToDevice.IPHONE, stringResource(R.string.howto_tab_iphone)),
                        Segment(HowToDevice.MAC, stringResource(R.string.howto_tab_mac)),
                        // TVs have no touchscreen: no "Control your Mac" tab there.
                    ) + if (LocalIsTv.current) emptyList() else listOf(
                        Segment(HowToDevice.TOUCH, stringResource(R.string.howto_tab_touch)),
                    ),
                    onSelect = { device = it },
                )
                Spacer(Modifier.height(18.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val steps = STEPS.getValue(device)
                    if (maxWidth > 640.dp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            steps.forEachIndexed { i, s -> StepCard(i + 1, s, deviceName, Modifier.weight(1f)) }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            steps.forEachIndexed { i, s -> StepCard(i + 1, s, deviceName, Modifier.fillMaxWidth()) }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.guide_same_wifi),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.textTertiary,
                )
            }
        }
    }
}

@Composable
private fun StepCard(number: Int, step: HowToStep, deviceName: String, modifier: Modifier) {
    val title = stringResource(step.title)
    GlassCard(modifier = modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.25f)
                .semantics { contentDescription = title },
        ) { drawSketch(step.sketch) }
        Spacer(Modifier.height(12.dp))
        Text("$number. $title", style = MaterialTheme.typography.titleMedium, color = Palette.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(step.body, deviceName),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.textSecondary,
        )
    }
}

// ---- sketches -------------------------------------------------------------------------------

private val Ink = Color(0xFFB9C3D6)
private val Faint = Color(0x33FFFFFF)
private val Accent = Palette.accent

private fun DrawScope.drawSketch(s: Sketch) = when (s) {
    Sketch.PHONE_SWIPE -> phone { inner ->
        // swipe down from the top-right corner
        val x = inner.right - inner.width * 0.18f
        val start = Offset(x, inner.top + inner.height * 0.04f)
        val end = Offset(x, inner.top + inner.height * 0.42f)
        drawLine(Accent, start, end, strokeWidth = 5f, cap = StrokeCap.Round)
        arrowHead(end, down = true)
        tapDot(start)
        appGrid(inner, rows = 4)
    }
    Sketch.PHONE_TILE -> phone { inner -> controlCenter(inner, highlightMirroring = true) }
    Sketch.PHONE_PICK -> phone { inner -> pickList(inner) }
    Sketch.MAC_MENUBAR -> laptop { screen ->
        val bar = screen.top + screen.height * 0.1f
        drawLine(Ink, Offset(screen.left, bar), Offset(screen.right, bar), strokeWidth = 2f)
        // a few menu-bar glyphs, the Control Center one (two toggles) highlighted
        val y = screen.top + screen.height * 0.05f
        for (i in 0 until 3) drawCircle(Faint, radius = 5f, center = Offset(screen.right - 140f + i * 26f, y))
        val cc = Offset(screen.right - 40f, y)
        drawRoundRect(Accent, Offset(cc.x - 16f, cc.y - 11f), Size(32f, 22f), CornerRadius(8f), style = Stroke(3f))
        drawLine(Accent, Offset(cc.x - 9f, cc.y - 4f), Offset(cc.x + 9f, cc.y - 4f), strokeWidth = 2.5f)
        drawLine(Accent, Offset(cc.x - 9f, cc.y + 4f), Offset(cc.x + 9f, cc.y + 4f), strokeWidth = 2.5f)
        tapDot(Offset(cc.x + 6f, cc.y + 22f))
        drawRect(Faint, Offset(screen.left + 20f, bar + 30f), Size(screen.width * 0.45f, screen.height * 0.5f), style = Stroke(2f))
    }
    Sketch.MAC_TILE -> laptop { screen ->
        val panel = Rect(screen.right - screen.width * 0.52f, screen.top + screen.height * 0.12f, screen.right - 12f, screen.bottom - 12f)
        drawRoundRect(Color(0x22FFFFFF), panel.topLeft, panel.size, CornerRadius(16f))
        controlCenter(panel, highlightMirroring = true)
    }
    Sketch.MAC_HELPER -> laptop { screen ->
        // menu-bar hand icon + a download arrow into the laptop
        val y = screen.top + screen.height * 0.06f
        drawCircle(Accent, radius = 10f, center = Offset(screen.right - 40f, y), style = Stroke(3f))
        tapDot(Offset(screen.right - 40f, y + 26f))
        val cx = screen.left + screen.width * 0.4f
        drawLine(Accent, Offset(cx, screen.top + screen.height * 0.25f), Offset(cx, screen.top + screen.height * 0.7f), strokeWidth = 6f, cap = StrokeCap.Round)
        arrowHead(Offset(cx, screen.top + screen.height * 0.7f), down = true)
        drawLine(Ink, Offset(cx - 50f, screen.top + screen.height * 0.82f), Offset(cx + 50f, screen.top + screen.height * 0.82f), strokeWidth = 5f, cap = StrokeCap.Round)
    }
    Sketch.MAC_ACCESS -> laptop { screen ->
        // settings list with one switch turned on
        for (i in 0 until 3) {
            val y = screen.top + screen.height * (0.2f + i * 0.22f)
            val on = i == 1
            drawLine(if (on) Accent else Faint, Offset(screen.left + 30f, y), Offset(screen.left + screen.width * 0.55f, y), strokeWidth = if (on) 6f else 4f, cap = StrokeCap.Round)
            val sw = Offset(screen.right - 90f, y - 14f)
            drawRoundRect(if (on) Accent else Faint, sw, Size(56f, 28f), CornerRadius(14f))
            drawCircle(Color.White, radius = 11f, center = Offset(if (on) sw.x + 42f else sw.x + 14f, sw.y + 14f))
            if (on) tapDot(Offset(sw.x + 28f, sw.y + 40f))
        }
    }
    Sketch.MAC_ALLOW -> laptop { screen ->
        // the Allow prompt with a code and two buttons
        val w = screen.width * 0.6f
        val h = screen.height * 0.62f
        val tl = Offset(screen.left + (screen.width - w) / 2, screen.top + (screen.height - h) / 2)
        drawRoundRect(Color(0x33FFFFFF), tl, Size(w, h), CornerRadius(14f))
        drawLine(Ink, Offset(tl.x + 24f, tl.y + h * 0.22f), Offset(tl.x + w * 0.8f, tl.y + h * 0.22f), strokeWidth = 6f, cap = StrokeCap.Round)
        for (i in 0 until 6) drawRoundRect(Accent, Offset(tl.x + 24f + i * (w - 48f) / 6f, tl.y + h * 0.36f), Size((w - 48f) / 6f - 8f, h * 0.18f), CornerRadius(4f), style = Stroke(3f))
        drawRoundRect(Accent, Offset(tl.x + 24f, tl.y + h * 0.68f), Size(w * 0.4f, h * 0.18f), CornerRadius(8f))
        drawRoundRect(Faint, Offset(tl.x + w * 0.52f, tl.y + h * 0.68f), Size(w * 0.4f, h * 0.18f), CornerRadius(8f))
        tapDot(Offset(tl.x + 24f + w * 0.2f, tl.y + h * 0.77f))
    }
    Sketch.MAC_PICK -> laptop { screen ->
        val panel = Rect(screen.right - screen.width * 0.56f, screen.top + screen.height * 0.12f, screen.right - 12f, screen.bottom - 12f)
        drawRoundRect(Color(0x22FFFFFF), panel.topLeft, panel.size, CornerRadius(16f))
        pickList(panel)
    }
}

/** Simple axis-aligned box used by the sketches. */
private data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val topLeft get() = Offset(left, top)
    val size get() = Size(width, height)
}

private inline fun DrawScope.phone(content: DrawScope.(Rect) -> Unit) {
    val h = size.height * 0.94f
    val w = h * 0.5f
    val l = (size.width - w) / 2f
    val t = (size.height - h) / 2f
    drawRoundRect(Ink, Offset(l, t), Size(w, h), CornerRadius(w * 0.16f), style = Stroke(4f))
    val inner = Rect(l + 10f, t + 10f, l + w - 10f, t + h - 10f)
    content(inner)
}

private inline fun DrawScope.laptop(content: DrawScope.(Rect) -> Unit) {
    val w = size.width * 0.9f
    val h = size.height * 0.72f
    val l = (size.width - w) / 2f
    val t = size.height * 0.06f
    drawRoundRect(Ink, Offset(l, t), Size(w, h), CornerRadius(14f), style = Stroke(4f))
    // base
    val baseY = t + h + 8f
    drawRoundRect(Ink, Offset(l - w * 0.06f, baseY), Size(w * 1.12f, size.height * 0.07f), CornerRadius(10f), style = Stroke(4f))
    content(Rect(l + 8f, t + 8f, l + w - 8f, t + h - 8f))
}

private fun DrawScope.appGrid(r: Rect, rows: Int) {
    val cols = 4
    val cell = r.width / (cols + 1)
    val dot = cell * 0.55f
    for (row in 0 until rows) for (col in 0 until cols) {
        val cx = r.left + cell * (col + 1)
        val cy = r.top + r.height * 0.52f + row * cell
        if (cy + dot / 2 < r.bottom) {
            drawRoundRect(Faint, Offset(cx - dot / 2, cy - dot / 2), Size(dot, dot), CornerRadius(dot * 0.25f))
        }
    }
}

/** Control Center: a 2x3 grid of tiles; the Screen Mirroring tile (two screens) highlighted. */
private fun DrawScope.controlCenter(r: Rect, highlightMirroring: Boolean) {
    val pad = r.width * 0.08f
    val tileW = (r.width - pad * 3) / 2f
    val tileH = (r.height - pad * 4) / 3f
    for (row in 0 until 3) for (col in 0 until 2) {
        val x = r.left + pad + col * (tileW + pad)
        val y = r.top + pad + row * (tileH + pad)
        val mirroring = row == 1 && col == 0
        if (mirroring && highlightMirroring) {
            drawRoundRect(Accent.copy(alpha = 0.18f), Offset(x, y), Size(tileW, tileH), CornerRadius(tileH * 0.3f))
            drawRoundRect(Accent, Offset(x, y), Size(tileW, tileH), CornerRadius(tileH * 0.3f), style = Stroke(4f))
            // two overlapping screens
            val gw = tileH * 0.5f
            val gh = gw * 0.65f
            val gx = x + tileW * 0.18f
            val gy = y + tileH / 2f - gh / 2f
            drawRoundRect(Accent, Offset(gx, gy), Size(gw, gh), CornerRadius(4f), style = Stroke(3f))
            drawRoundRect(Accent, Offset(gx + gw * 0.35f, gy + gh * 0.35f), Size(gw, gh), CornerRadius(4f), style = Stroke(3f))
            drawLine(Accent, Offset(gx + gw * 1.6f, y + tileH * 0.5f), Offset(x + tileW * 0.88f, y + tileH * 0.5f), strokeWidth = 3f)
            tapDot(Offset(x + tileW * 0.75f, y + tileH * 0.75f))
        } else {
            drawRoundRect(Faint, Offset(x, y), Size(tileW, tileH), CornerRadius(tileH * 0.3f))
        }
    }
}

/** The device list with the receiver highlighted. */
private fun DrawScope.pickList(r: Rect) {
    val pad = r.width * 0.08f
    val rowH = r.height * 0.14f
    val top = r.top + r.height * 0.22f
    drawLine(Ink, Offset(r.left + pad, r.top + r.height * 0.12f), Offset(r.left + r.width * 0.6f, r.top + r.height * 0.12f), strokeWidth = 6f, cap = StrokeCap.Round)
    for (i in 0 until 3) {
        val y = top + i * (rowH + pad * 0.6f)
        val chosen = i == 1
        val color = if (chosen) Accent else Faint
        if (chosen) drawRoundRect(Accent.copy(alpha = 0.18f), Offset(r.left + pad * 0.5f, y), Size(r.width - pad, rowH), CornerRadius(rowH * 0.3f))
        // device glyph + name line
        drawRoundRect(color, Offset(r.left + pad, y + rowH * 0.28f), Size(rowH * 0.6f, rowH * 0.44f), CornerRadius(3f), style = Stroke(3f))
        drawLine(color, Offset(r.left + pad + rowH, y + rowH / 2), Offset(r.left + r.width * (if (chosen) 0.78f else 0.6f), y + rowH / 2), strokeWidth = if (chosen) 6f else 4f, cap = StrokeCap.Round)
        if (chosen) tapDot(Offset(r.right - pad * 1.6f, y + rowH / 2))
    }
}

private fun DrawScope.tapDot(c: Offset) {
    drawCircle(Accent.copy(alpha = 0.25f), radius = 22f, center = c)
    drawCircle(Accent, radius = 9f, center = c)
}

private fun DrawScope.arrowHead(tip: Offset, down: Boolean) {
    val d = if (down) -1f else 1f
    val p = Path().apply {
        moveTo(tip.x - 12f, tip.y + d * 14f)
        lineTo(tip.x, tip.y)
        lineTo(tip.x + 12f, tip.y + d * 14f)
    }
    drawPath(p, Accent, style = Stroke(5f, cap = StrokeCap.Round, pathEffect = PathEffect.cornerPathEffect(4f)))
}
