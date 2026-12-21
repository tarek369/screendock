package com.cressu.screendock.settings

/**
 * Whether video quality is "Auto" (the app picks what this device decodes smoothly) or "Custom"
 * (the user's size and frame rate). Pure, unit-tested.
 */
object QualityMode {
    /**
     * [stored] null = never saved (an install from before Auto existed): someone who left
     * resolution on Native and never picked a frame rate gets Auto; anyone who chose a size or a
     * rate keeps exactly that as Custom. "Chose a rate" also means a stored rate other than 60:
     * [fpsExplicit] only exists since 0.3.17, so older picks of 30 fps are recognised that way. (A
     * size or rate the old automatic fallback saved counts as a choice too; such users can switch
     * to Auto themselves.)
     */
    fun isAuto(stored: Boolean?, maxWidth: Int, fpsExplicit: Boolean, storedFps: Int? = null): Boolean =
        stored ?: (maxWidth == 0 && !fpsExplicit && (storedFps ?: FpsPolicy.DEFAULT_FPS) == FpsPolicy.DEFAULT_FPS)
}
