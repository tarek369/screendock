package com.cressu.screendock.touch

import kotlin.math.hypot

/**
 * Turns finger input on the mirrored picture into Mac mouse input (pure, unit-tested):
 * - one finger: tap = click, drag = press-move-release (nothing is sent until the finger
 *   either lifts or moves past [slopPx], so a tap never turns into a tiny drag);
 * - two fingers: move = scroll (natural direction), quick tap = right-click.
 * [toPicture] maps view pixels to normalized picture coordinates (null = outside the picture,
 * e.g. on a letterbox bar). Returns what to send; [Result.tap] marks a plain one-finger tap.
 */
class GestureInterpreter(
    private val slopPx: Float,
    private val toPicture: (Float, Float) -> Pair<Double, Double>?,
) {
    data class Result(val events: List<TouchEvent> = emptyList(), val tap: Boolean = false)

    private enum class Mode { IDLE, PENDING, DRAG, TWO, LIFT }

    private var mode = Mode.IDLE
    private var startX = 0f
    private var startY = 0f
    private var startTime = 0L
    private var start: Pair<Double, Double>? = null
    private var last: Pair<Double, Double>? = null
    private var twoStartX = 0f
    private var twoStartY = 0f
    private var twoLast: Pair<Double, Double>? = null
    private var twoMoved = false

    /** First finger down (pointers = 1) or another finger joining. */
    fun down(x: Float, y: Float, timeMs: Long, pointers: Int, centroidX: Float, centroidY: Float): Result {
        if (pointers == 1) {
            val p = toPicture(x, y) ?: run { mode = Mode.LIFT; return Result() }
            mode = Mode.PENDING
            startX = x; startY = y; startTime = timeMs
            start = p; last = p
            return Result()
        }
        if (pointers == 2 && mode == Mode.PENDING) {
            mode = Mode.TWO
            twoStartX = centroidX; twoStartY = centroidY; startTime = timeMs
            twoLast = toPicture(centroidX, centroidY)
            twoMoved = false
        }
        return Result()
    }

    /** Pointer positions changed; for two fingers pass their centroid. */
    fun move(x: Float, y: Float, pointers: Int, centroidX: Float, centroidY: Float): Result = when (mode) {
        Mode.PENDING -> {
            if (hypot(x - startX, y - startY) <= slopPx) Result() else {
                mode = Mode.DRAG
                val p = toPicture(x, y) ?: last!!
                last = p
                Result(listOf(TouchEvent.Down(start!!.first, start!!.second), TouchEvent.Move(p.first, p.second)))
            }
        }
        Mode.DRAG -> {
            val p = toPicture(x, y) ?: last!!
            last = p
            Result(listOf(TouchEvent.Move(p.first, p.second)))
        }
        Mode.TWO -> {
            if (pointers < 2) Result() else {
                if (hypot(centroidX - twoStartX, centroidY - twoStartY) > slopPx) twoMoved = true
                val p = toPicture(centroidX, centroidY)
                val prev = twoLast
                twoLast = p ?: prev
                if (!twoMoved || p == null || prev == null) Result() else {
                    val dx = p.first - prev.first
                    val dy = p.second - prev.second
                    if (dx == 0.0 && dy == 0.0) Result()
                    else Result(listOf(TouchEvent.Scroll(p.first, p.second, dx, dy)))
                }
            }
        }
        else -> Result()
    }

    /** A finger lifted; [remaining] = fingers still down. */
    fun up(x: Float, y: Float, timeMs: Long, remaining: Int): Result {
        val r = when (mode) {
            Mode.PENDING -> {
                val p = start!!
                Result(listOf(TouchEvent.Down(p.first, p.second), TouchEvent.Up(p.first, p.second)), tap = true)
            }
            Mode.DRAG -> {
                val p = toPicture(x, y) ?: last!!
                Result(listOf(TouchEvent.Up(p.first, p.second)))
            }
            Mode.TWO -> {
                val p = twoLast
                if (!twoMoved && timeMs - startTime <= RIGHT_CLICK_MAX_MS && p != null) {
                    Result(listOf(TouchEvent.RightClick(p.first, p.second)))
                } else Result()
            }
            else -> Result()
        }
        mode = if (remaining > 0) Mode.LIFT else Mode.IDLE
        return r
    }

    /** Gesture cancelled (e.g. the system took it): release a held button. */
    fun cancel(): Result {
        val r = if (mode == Mode.DRAG) last?.let { Result(listOf(TouchEvent.Up(it.first, it.second))) } ?: Result() else Result()
        mode = Mode.IDLE
        return r
    }

    companion object {
        const val RIGHT_CLICK_MAX_MS = 350L
    }
}
