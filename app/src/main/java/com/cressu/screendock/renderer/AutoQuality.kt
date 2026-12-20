package com.cressu.screendock.renderer

/**
 * "Auto" video quality (pure, unit-tested): which mirroring mode this device should advertise,
 * from what a short decoder test (or, when it cannot be tested, the decoder's specs) said.
 *
 * A [Tier] is a box and a frame rate. The panel is fitted into each box (aspect kept, never
 * upscaled), so a 1600x720 phone gets 1600x720 from both the 4K and the 1080p tiers (one
 * candidate) and 1280x576 from the 720p tier. Candidates follow the ladder (size before frame
 * rate, as the mode chooser does) and each one is lighter to decode than the one before: a
 * tier that would be heavier for this panel (1280x576@60 after 1600x720@30) is left out, so a
 * step down never raises the load.
 */
object AutoQuality {

    data class Tier(val boxW: Int, val boxH: Int, val fps: Int)

    /** Best first. Index = quality rank (0 best). */
    val LADDER = listOf(
        Tier(3840, 2160, 60),
        Tier(3840, 2160, 30),
        Tier(1920, 1080, 60),
        Tier(1920, 1080, 30),
        Tier(1280, 720, 60),
        Tier(1280, 720, 30),
    )

    /** Required decode speed over the target rate: a real screen is harder than the test clip. */
    const val HEADROOM = 1.25

    /** One distinct mode for this panel; [tier] is its LADDER index (the best tier that gives it). */
    data class Candidate(val tier: Int, val width: Int, val height: Int, val fps: Int) {
        val pixelRate: Long get() = width.toLong() * height * fps
    }

    /** Distinct modes for a landscape [panelW]x[panelH], best first, each lighter than the last. */
    fun candidates(panelW: Int, panelH: Int): List<Candidate> {
        if (panelW <= 0 || panelH <= 0) return emptyList()
        val w = maxOf(panelW, panelH)
        val h = minOf(panelW, panelH)
        val out = ArrayList<Candidate>()
        LADDER.forEachIndexed { i, t ->
            val (fw, fh) = DecoderSizing.fit(w, h, t.boxW, t.boxH)
            val c = Candidate(i, fw, fh, t.fps)
            val prev = out.lastOrNull()
            if (prev == null || c.pixelRate < prev.pixelRate) out += c
        }
        return out
    }

    /** A smaller test clip must keep at least this share of the mode's pixels to stand in for it. */
    const val MIN_TEST_PIXEL_SHARE = 0.4

    /**
     * Same-shape size (16-aligned, within [maxW]x[maxH]) to test a [w]x[h] mode at when the encoder
     * cannot make the full size; null when it would be too small to say anything.
     */
    fun testSize(w: Int, h: Int, maxW: Int, maxH: Int): Pair<Int, Int>? {
        val (fw, fh) = DecoderSizing.fit(w, h, maxW, maxH)
        val tw = fw / 16 * 16
        val th = fh / 16 * 16
        if (tw <= 0 || th <= 0) return null
        return if (tw.toDouble() * th >= w.toDouble() * h * MIN_TEST_PIXEL_SHARE) tw to th else null
    }

    /** Decode rate measured at [tw]x[th], scaled to [w]x[h] (decode work grows with the pixel count). */
    fun scaledFps(measured: Double, tw: Int, th: Int, w: Int, h: Int): Double =
        if (tw == w && th == h) measured else measured * (tw.toDouble() * th) / (w.toDouble() * h)

    /** Short of passing, but within reach of noise (at least 60% of what is needed): worth a second run. */
    fun isNearMiss(measuredFps: Double, targetFps: Int): Boolean =
        !passes(measuredFps, targetFps) && measuredFps >= targetFps * HEADROOM * NEAR_MISS_SHARE

    private const val NEAR_MISS_SHARE = 0.6

    /** True when a measured decode speed is enough for [targetFps] (with [HEADROOM]). */
    fun passes(measuredFps: Double, targetFps: Int): Boolean = measuredFps >= targetFps * HEADROOM

    /**
     * The mode to advertise: the best candidate that passed and is not above the [ceilingTier]
     * (a tier index set after playback stuttered). Without a passing candidate: the lowest one.
     */
    fun pick(candidates: List<Candidate>, bestPassedTier: Int?, ceilingTier: Int?): Candidate? {
        if (candidates.isEmpty()) return null
        val floor = maxOf(bestPassedTier ?: candidates.last().tier, ceilingTier ?: 0)
        return candidates.firstOrNull { it.tier >= floor } ?: candidates.last()
    }

    /** The tier one step below [current] for this panel, or null when [current] is already the lowest. */
    fun lowerTier(candidates: List<Candidate>, current: Int): Int? =
        candidates.firstOrNull { it.tier > current }?.tier

    /** One automatic step down in "Auto": H.265 off first (when it was advertised), then a lower tier. */
    sealed interface Step {
        data object H265Off : Step
        data class Lower(val tier: Int) : Step
    }

    fun nextStep(candidates: List<Candidate>, currentTier: Int?, h265Advertised: Boolean): Step? {
        if (h265Advertised) return Step.H265Off
        val current = currentTier ?: return candidates.getOrNull(1)?.let { Step.Lower(it.tier) }
        return lowerTier(candidates, current)?.let { Step.Lower(it) }
    }

    /** The candidate closest to (and not above) an advertised mode; used when there is no test result. */
    fun tierOf(candidates: List<Candidate>, width: Int, height: Int, fps: Int): Int? {
        if (candidates.isEmpty()) return null
        val rate = width.toLong() * height * fps
        return (candidates.firstOrNull { it.pixelRate <= rate } ?: candidates.last()).tier
    }

    /** "1600 × 720 · 30 fps" */
    fun label(width: Int, height: Int, fps: Int): String = "$width × $height · $fps fps"
}
