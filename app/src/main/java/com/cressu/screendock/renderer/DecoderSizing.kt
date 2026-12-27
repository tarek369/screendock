package com.cressu.screendock.renderer

/**
 * Pure decoder-capability decisions (unit-tested; no Android types).
 *
 * Adapted from jqssun/android-airplay-server PR #31 (GPL-3.0): strict hardware decoders
 * (e.g. Adreno 610, Mali-470 TV chips) reject streams beyond their real limits and stay black,
 * so the advertised mirroring size is capped to what the decoder supports, and a failed
 * decoder start falls back to other decoders for the same format.
 */
object DecoderSizing {

    /** Upper bounds a decoder reports for one MIME type. */
    data class Limits(val maxWidth: Int, val maxHeight: Int)

    /** One decoder from MediaCodecList, reduced to what the fallback order needs. */
    data class Candidate(val name: String, val softwareOnly: Boolean)

    /** What is advertised to the sender: a size and a frame rate that the decoder accepts together. */
    data class Mode(val width: Int, val height: Int, val fps: Int)

    /** Used when a decoder's limits are unknown: 1080p is decodable on every device. */
    val SAFE_DEFAULT = Limits(1920, 1080)

    private const val SHRINK_NUM = 9
    private const val SHRINK_DEN = 10
    private const val MAX_SHRINK_STEPS = 12
    private const val MIN_EDGE = 320
    private const val SAFE_FPS = 30
    private const val MIN_ALIGN = 16

    /**
     * Tightest limits across the decoders the sender may pick (H.264 always, H.265 when
     * advertised). An unknown entry (null) counts as [SAFE_DEFAULT].
     */
    fun combine(limits: List<Limits?>): Limits {
        if (limits.isEmpty()) return SAFE_DEFAULT
        return limits.map { it ?: SAFE_DEFAULT }
            .reduce { a, b -> Limits(minOf(a.maxWidth, b.maxWidth), minOf(a.maxHeight, b.maxHeight)) }
    }

    /**
     * Scale [width]x[height] down (never up), keeping the aspect ratio, until it fits [limits]
     * and [sizeOk] accepts it (decoders can have area/alignment limits beyond max width/height).
     * Results are even. Inputs <= 0 are returned unchanged.
     */
    fun capToDecoder(
        width: Int,
        height: Int,
        limits: Limits,
        sizeOk: (Int, Int) -> Boolean = { _, _ -> true },
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        var (w, h) = fit(width, height, limits.maxWidth, limits.maxHeight)
        var steps = 0
        while (!sizeOk(w, h) && steps < MAX_SHRINK_STEPS && minOf(w, h) > MIN_EDGE) {
            w = even(w.toLong() * SHRINK_NUM / SHRINK_DEN)
            h = even(h.toLong() * SHRINK_NUM / SHRINK_DEN)
            steps++
        }
        return w to h
    }


    /**
     * Picks the size and frame rate to advertise, in this order:
     *  1. the wanted size (fitted to [limits]) at the wanted [fps];
     *  2. the same size at 30 fps, when the rate is not the user's choice ([fpsExplicit] false);
     *  3. smaller sizes (9/10 steps, rounded down to the decoder's alignment, at least 16) at
     *     the rate from step 2 (30 fps unless the user chose a higher one) until [supports] accepts.
     *
     * Step 2 comes first because a tablet or phone panel is what the user expects to see in full:
     * a Helio P35 decodes 1600x720 at 30 fps, and shrinking to 1048x468 at 60 fps (the old
     * behaviour) produced a non-aligned size the hardware HEVC decoder could not keep up with.
     * A size the decoder accepts as-is is never shrunk or re-aligned, so working devices do not change.
     * [supports] is (width, height, fps) -> accepted; [alignW]/[alignH] are the decoder's
     * width/height alignments (16 is always used at minimum when shrinking).
     */
    fun chooseMode(
        width: Int,
        height: Int,
        fps: Int,
        fpsExplicit: Boolean,
        limits: Limits,
        alignW: Int = 1,
        alignH: Int = 1,
        supports: (Int, Int, Int) -> Boolean,
    ): Mode {
        if (width <= 0 || height <= 0) return Mode(width, height, fps)
        val (bw, bh) = fit(width, height, limits.maxWidth, limits.maxHeight)
        if (supports(bw, bh, fps)) return Mode(bw, bh, fps)
        val canLower = !fpsExplicit && fps > SAFE_FPS
        if (canLower && supports(bw, bh, SAFE_FPS)) return Mode(bw, bh, SAFE_FPS)
        val shrinkFps = if (canLower) SAFE_FPS else fps
        val stepW = lcm(MIN_ALIGN, alignW.coerceAtLeast(1))
        val stepH = lcm(MIN_ALIGN, alignH.coerceAtLeast(1))
        var w = bw
        var h = bh
        var steps = 0
        while (steps < MAX_SHRINK_STEPS && minOf(w, h) > MIN_EDGE) {
            w = alignDown(w.toLong() * SHRINK_NUM / SHRINK_DEN, stepW)
            h = alignDown(h.toLong() * SHRINK_NUM / SHRINK_DEN, stepH)
            steps++
            if (supports(w, h, shrinkFps)) break
        }
        return Mode(w, h, shrinkFps)
    }

    /**
     * Whether to advertise H.265: the user wants it, the default HEVC decoder is hardware (a
     * software HEVC decoder cannot keep up with a phone screen, and the sender then streams HEVC
     * it cannot show), and it accepts the final size and rate.
     */
    fun advertiseH265(userWants: Boolean, hevcHardware: Boolean, hevcSupportsMode: Boolean): Boolean =
        userWants && hevcHardware && hevcSupportsMode

    private fun alignDown(v: Long, step: Int): Int = ((v / step) * step).toInt().coerceAtLeast(step)

    private fun lcm(a: Int, b: Int): Int = a / gcd(a, b) * b

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** Largest even size with the same aspect that fits in maxW x maxH (no upscaling). */
    fun fit(width: Int, height: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
        if (maxW <= 0 || maxH <= 0) return even(width.toLong()) to even(height.toLong())
        if (width <= maxW && height <= maxH) return even(width.toLong()) to even(height.toLong())
        // Compare width/maxW vs height/maxH without floating point.
        return if (width.toLong() * maxH >= height.toLong() * maxW) {
            even(maxW.toLong()) to even(height.toLong() * maxW / width)
        } else {
            even(width.toLong() * maxH / height) to even(maxH.toLong())
        }
    }

    /**
     * Decoders to try after the default one ([failedName]) could not start: other hardware
     * decoders first, then software ones (c2.android.* / OMX.google.*). Order within each group
     * follows MediaCodecList (the platform's preference order).
     */
    fun fallbackOrder(candidates: List<Candidate>, failedName: String?): List<String> {
        val rest = candidates.filter { !it.name.equals(failedName, ignoreCase = true) }.distinctBy { it.name }
        val (sw, hw) = rest.partition { it.softwareOnly || isSoftwareName(it.name) }
        return hw.map { it.name } + sw.map { it.name }
    }

    /** Name-based software detection for API < 29 (no MediaCodecInfo.isSoftwareOnly). */
    fun isSoftwareName(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") ||
            (!n.startsWith("omx.") && !n.startsWith("c2."))
    }

    private fun even(v: Long): Int = (v.toInt() and 1.inv()).coerceAtLeast(2)
}
