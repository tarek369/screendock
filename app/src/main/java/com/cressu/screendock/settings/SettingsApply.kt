package com.cressu.screendock.settings

/**
 * Which setting changes the running receiver only picks up after a restart (they are baked into
 * the advertised mDNS records or the native server / audio engine at start). Everything else is
 * read live by the service, so it takes effect as soon as it is saved.
 */
object SettingsApply {
    fun needsRestart(running: AirPlaySettings, edited: AirPlaySettings): Boolean =
        running.displayName.trim() != edited.displayName.trim() ||
            running.qualityAuto != edited.qualityAuto ||
            running.maxWidth != edited.maxWidth ||
            running.maxHeight != edited.maxHeight ||
            running.maxFps != edited.maxFps ||
            running.h265Enabled != edited.h265Enabled ||
            running.pinMode != edited.pinMode ||
            (edited.pinMode == PinMode.FIXED && running.fixedPin != edited.fixedPin) ||
            running.hlsEnabled != edited.hlsEnabled ||
            running.lowLatencyAudio != edited.lowLatencyAudio ||
            (edited.lowLatencyAudio && running.audioCushionMs != edited.audioCushionMs)
}
