package com.cressu.screendock.renderer

/**
 * Decides, from the 5 s in/out frame-rate ticks, that this device's decoder cannot keep up with
 * what the sender streams (pure and unit-tested).
 *
 * Verdict (latched until [reset]):
 *  - [Reason.OUTPUT_BEHIND]: for [windowTicks] ticks in a row (2 x 5 s = 10 s) frames arrived at
 *    [minInFps] or more but fewer than [outRatio] of them were shown; or
 *  - [Reason.BACKLOG_OVERFLOWS]: the decoder backlog overflowed [overflowLimit] times.
 *
 * A sender that only transmits when the screen changes (a Mac showing a still page) stays below
 * [minInFps], so it is never judged slow. Until the session has shown its FIRST frame no verdict
 * is given at all: that is the no-picture case (no surface, decoder never started), which
 * NoPicturePolicy handles with a receiver restart. A decoder that showed frames and then froze
 * (out 0) is still judged slow.
 */
class SlowDecoderDetector(
    private val windowTicks: Int = 2,
    private val minInFps: Double = 20.0,
    private val outRatio: Double = 0.5,
    private val overflowLimit: Int = 3,
) {
    enum class Reason { OUTPUT_BEHIND, BACKLOG_OVERFLOWS }

    private var behindTicks = 0
    var verdict: Reason? = null
        private set

    /**
     * Feed one tick. [anyFrameShown] = the session has shown at least one frame so far.
     * Returns the reason the first time the verdict is reached, else null.
     */
    fun onTick(inFps: Double, outFps: Double, overflowsTotal: Int, anyFrameShown: Boolean = true): Reason? {
        if (verdict != null) return null
        if (!anyFrameShown) { behindTicks = 0; return null }
        behindTicks = if (inFps >= minInFps && outFps < inFps * outRatio) behindTicks + 1 else 0
        val reason = when {
            overflowsTotal >= overflowLimit -> Reason.BACKLOG_OVERFLOWS
            behindTicks >= windowTicks -> Reason.OUTPUT_BEHIND
            else -> null
        }
        verdict = reason
        return reason
    }

    fun reset() {
        behindTicks = 0
        verdict = null
    }
}
