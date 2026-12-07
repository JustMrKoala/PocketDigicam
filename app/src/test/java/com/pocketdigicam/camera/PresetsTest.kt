package com.pocketdigicam.camera

import com.pocketdigicam.render.Look
import com.pocketdigicam.render.LookParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetsTest {

    @Test
    fun hasFourUniquelyNamedPresets() {
        assertEquals(4, Presets.all.size)
        assertEquals(Presets.all.size, Presets.all.map { it.name }.toSet().size)
    }

    @Test
    fun everyPresetIsFourByThree() {
        for (p in Presets.all) {
            assertEquals("${p.name} photo aspect", 0, p.photoWidth * 3 - p.photoHeight * 4)
            assertEquals("${p.name} video aspect", 0, p.defaultVideoWidth * 3 - p.defaultVideoHeight * 4)
        }
    }

    @Test
    fun jpegQualityIsWithinCheapCameraRange() {
        for (p in Presets.all) {
            assertTrue("${p.name} quality ${p.jpegQuality}", p.jpegQuality in 60..75)
        }
    }

    @Test
    fun loResDropsQualityButKeepsItAboveFloor() {
        for (p in Presets.all) {
            val normal = p.resolve(1f, loRes = false)
            val lo = p.resolve(1f, loRes = true)
            assertTrue(lo.jpegQuality < normal.jpegQuality)
            assertTrue(lo.jpegQuality >= 30)
            assertEquals(0.5f, lo.loResFactor, 0f)
            assertEquals(1f, normal.loResFactor, 0f)
            assertTrue(lo.look[Look.CHROMA_NOISE] > normal.look[Look.CHROMA_NOISE])
        }
    }

    @Test
    fun zeroIntensityIsNeutralLook() {
        for (p in Presets.all) {
            assertEquals(LookParams.neutral(), p.resolve(0f, loRes = false).look)
        }
    }

    @Test
    fun fullIntensityMatchesPresetBase() {
        for (p in Presets.all) {
            assertEquals(p.base, p.resolve(1f, loRes = false).look)
        }
    }

    @Test
    fun intensityIsClampedToSafeRange() {
        val p = Presets.all.first()
        assertEquals(p.resolve(1.5f, false).look, p.resolve(9f, false).look)
        assertEquals(p.resolve(0f, false).look, p.resolve(-3f, false).look)
    }

    @Test
    fun unknownIdFallsBackToFirstPreset() {
        assertEquals(Presets.all.first(), Presets.byId("nope"))
    }
}
