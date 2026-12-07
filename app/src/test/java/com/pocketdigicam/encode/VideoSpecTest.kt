package com.pocketdigicam.encode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSpecTest {

    @Test
    fun vgaAt30FpsByDefault() {
        val spec = VideoSpec.of(qvga = false, fps15 = false)
        assertEquals(640, spec.width)
        assertEquals(480, spec.height)
        assertEquals(30, spec.fps)
    }

    @Test
    fun qvgaAt15Fps() {
        val spec = VideoSpec.of(qvga = true, fps15 = true)
        assertEquals(320, spec.width)
        assertEquals(240, spec.height)
        assertEquals(15, spec.fps)
    }

    @Test
    fun everySizeIsFourByThreeAndBitrateIsInSpecRange() {
        for (qvga in listOf(false, true)) for (fps15 in listOf(false, true)) {
            val spec = VideoSpec.of(qvga, fps15)
            assertEquals(0, spec.width * 3 - spec.height * 4)
            assertTrue("bitrate ${spec.bitrate}", spec.bitrate in 1_500_000..3_000_000)
        }
    }
}
