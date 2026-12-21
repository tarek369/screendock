package com.cressu.screendock.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsApplyTest {
    private val base = AirPlaySettings(displayName = "ScreenDock (Pad)")

    @Test fun `live settings never need a restart`() {
        val live = base.copy(
            responsiveMirroring = !base.responsiveMirroring,
            syncSenderVolume = !base.syncSenderVolume,
            askBeforeAllow = !base.askBeforeAllow,
            autoOpenOnConnect = !base.autoOpenOnConnect,
            returnToPreviousApp = !base.returnToPreviousApp,
            keepScreenOnAudio = !base.keepScreenOnAudio,
            autoStartOnBoot = !base.autoStartOnBoot,
            scaleMode = "FILL",
        )
        assertFalse(SettingsApply.needsRestart(base, live))
        assertFalse(SettingsApply.needsRestart(base, base.copy(displayName = " ScreenDock (Pad) ")))
    }

    @Test fun `advertised and engine settings need a restart`() {
        assertTrue(SettingsApply.needsRestart(base, base.copy(displayName = "Living room")))
        assertTrue(SettingsApply.needsRestart(base, base.copy(maxWidth = 1920, maxHeight = 1080)))
        assertTrue(SettingsApply.needsRestart(base, base.copy(maxFps = 30)))
        assertTrue(SettingsApply.needsRestart(base, base.copy(qualityAuto = !base.qualityAuto)))
        assertTrue(SettingsApply.needsRestart(base, base.copy(h265Enabled = !base.h265Enabled)))
        assertTrue(SettingsApply.needsRestart(base, base.copy(pinMode = PinMode.RANDOM)))
        assertTrue(SettingsApply.needsRestart(base, base.copy(hlsEnabled = !base.hlsEnabled)))
        assertTrue(SettingsApply.needsRestart(base, base.copy(lowLatencyAudio = !base.lowLatencyAudio)))
    }

    @Test fun `pin and cushion only matter when their mode is on`() {
        assertFalse(SettingsApply.needsRestart(base, base.copy(fixedPin = "1234")))
        val fixed = base.copy(pinMode = PinMode.FIXED, fixedPin = "1234")
        assertTrue(SettingsApply.needsRestart(fixed, fixed.copy(fixedPin = "5678")))
        assertFalse(SettingsApply.needsRestart(base, base.copy(audioCushionMs = 80)))
        val oboe = base.copy(lowLatencyAudio = true)
        assertTrue(SettingsApply.needsRestart(oboe, oboe.copy(audioCushionMs = 80)))
    }
}
