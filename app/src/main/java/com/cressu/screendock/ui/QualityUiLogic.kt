package com.cressu.screendock.ui

import com.cressu.screendock.renderer.DecoderSizing

/** Pure helpers for the Video quality card (unit-tested). */
object QualityUiLogic {

    /**
     * True when a Custom choice asks for more than this device's decoder test passed. A chosen box
     * (720p/1080p/4K) is fitted to the panel like the sender does; 0x0 = Native = the panel.
     * False when there is no test result to compare with.
     */
    fun customExceedsTested(
        panelW: Int, panelH: Int,
        maxW: Int, maxH: Int, fps: Int,
        bestW: Int, bestH: Int, bestFps: Int,
    ): Boolean {
        if (bestW <= 0 || bestH <= 0 || bestFps <= 0 || panelW <= 0 || panelH <= 0) return false
        val pw = maxOf(panelW, panelH)
        val ph = minOf(panelW, panelH)
        val (w, h) = if (maxW > 0 && maxH > 0) DecoderSizing.fit(pw, ph, maxW, maxH) else pw to ph
        return w.toLong() * h * fps > bestW.toLong() * bestH * bestFps
    }

    /** "1600 × 720 · 30 fps", or null before the receiver has advertised anything. */
    fun modeLabel(w: Int, h: Int, fps: Int): String? = if (w > 0 && h > 0 && fps > 0) "$w × $h · $fps fps" else null
}
