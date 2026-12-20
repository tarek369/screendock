package com.cressu.screendock.settings

/**
 * Whether the frame rate is something the user chose, or just the default (pure, unit-tested).
 *
 * The Settings screen writes every field on Apply, so "a value is stored" proves nothing. The
 * user chose a rate only when they changed it away from what was stored (or the 60 fps default).
 * An unchosen rate may be lowered to 30 fps automatically when the decoder cannot keep up;
 * a chosen one is always honoured. Once chosen it stays chosen.
 */
object FpsPolicy {
    const val DEFAULT_FPS = 60

    /** [byUser] false for app-made changes (automatic quality fallback), which never mark a choice. */
    fun explicitAfterWrite(wasExplicit: Boolean, storedFps: Int?, newFps: Int, byUser: Boolean): Boolean =
        wasExplicit || (byUser && newFps != (storedFps ?: DEFAULT_FPS))
}
