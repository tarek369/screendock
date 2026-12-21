package com.cressu.screendock.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the Settings "Video quality" card and the idle screen show about the quality in use.
 * Written by [AirPlayService] (advertised mode, panel) and [AutoQualityController] (test state).
 */
data class AutoQualityUi(
    /** The decode test is running right now. */
    val testing: Boolean = false,
    /** A test result exists for this device and app build. */
    val tested: Boolean = false,
    /** The result came from the decode test (false = from the decoder's published numbers). */
    val measured: Boolean = false,
    /** A lower limit is in force because playback stuttered or showed nothing. */
    val limited: Boolean = false,
    /** Best mode the test passed (0 = unknown); for the Custom-mode warning. */
    val bestWidth: Int = 0,
    val bestHeight: Int = 0,
    val bestFps: Int = 0,
    /** What the receiver advertises now (0 = receiver not started yet). */
    val advertisedWidth: Int = 0,
    val advertisedHeight: Int = 0,
    val advertisedFps: Int = 0,
    val h265: Boolean = false,
    /** Landscape panel size the modes are fitted to. */
    val panelWidth: Int = 0,
    val panelHeight: Int = 0,
)

object AutoQualityStatus {
    private val _state = MutableStateFlow(AutoQualityUi())
    val state: StateFlow<AutoQualityUi> = _state.asStateFlow()

    fun current(): AutoQualityUi = _state.value

    fun update(transform: (AutoQualityUi) -> AutoQualityUi) = _state.update(transform)
}
