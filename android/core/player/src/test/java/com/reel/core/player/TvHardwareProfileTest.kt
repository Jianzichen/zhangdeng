package com.reel.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHardwareProfileTest {

    @Test
    fun `detects Kaiboer Realtek Blu-ray box as HIGH_END_BLURAY`() {
        val profile = TvHardwareProfile.resolve(
            totalRamMb = 1950,
            isLowRamFlag = false,
            cpuCores = 4,
            supportsHardware4kHevc = true,
            boardHint = "realtek kaiboer_4k_galaxy kylin32",
            sdkInt = 23
        )
        assertEquals(TvDeviceTier.HIGH_END_BLURAY, profile.tier)
        assertEquals(64 * 1024 * 1024, profile.vodTargetBufferBytes)
        assertEquals(200, profile.livePlaybackBufferMs)
        assertTrue(profile.forceHighestSupportedBitrate)
        assertEquals(Int.MAX_VALUE, profile.maxVideoHeight)
    }

    @Test
    fun `detects 1GB operator STB as LOW_RAM_STB with safe 16MB buffer`() {
        val profile = TvHardwareProfile.resolve(
            totalRamMb = 1024,
            isLowRamFlag = true,
            cpuCores = 4,
            supportsHardware4kHevc = false,
            boardHint = "cmcc unt403a hi3798mv310",
            sdkInt = 28
        )
        assertEquals(TvDeviceTier.LOW_RAM_STB, profile.tier)
        assertEquals(16 * 1024 * 1024, profile.vodTargetBufferBytes)
        assertFalse(profile.forceHighestSupportedBitrate)
        assertEquals(1080, profile.maxVideoHeight)
        assertFalse(profile.enableSeamlessFrameRateSwitch)
    }

    @Test
    fun `detects mainstream smart TV as STANDARD_TV`() {
        val profile = TvHardwareProfile.resolve(
            totalRamMb = 2048,
            isLowRamFlag = false,
            cpuCores = 4,
            supportsHardware4kHevc = true,
            boardHint = "xiaomi mitv mt9652",
            sdkInt = 30
        )
        assertEquals(TvDeviceTier.STANDARD_TV, profile.tier)
        assertEquals(32 * 1024 * 1024, profile.vodTargetBufferBytes)
        assertTrue(profile.forceHighestSupportedBitrate)
        assertEquals(Int.MAX_VALUE, profile.maxVideoHeight)
    }
}
