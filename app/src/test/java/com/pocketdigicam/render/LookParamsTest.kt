package com.pocketdigicam.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookParamsTest {

    @Test
    fun defaultsAreWithinRange() {
        val params = LookParams()
        for (p in Look.entries) {
            assertTrue("${p.key} default ${params[p]} out of range", params[p] in p.min..p.max)
            assertTrue("${p.key} neutral out of range", p.neutral in p.min..p.max)
        }
    }

    @Test
    fun neutralHasEveryEffectOff() {
        val neutral = LookParams.neutral()
        assertEquals(1f, neutral[Look.SATURATION], 0f)
        assertEquals(0f, neutral[Look.BLOOM_AMOUNT], 0f)
        assertEquals(0f, neutral[Look.SMEAR_AMOUNT], 0f)
        assertEquals(0f, neutral[Look.CHROMA_NOISE], 0f)
        assertEquals(0f, neutral[Look.FLASH_SIM], 0f)
    }

    @Test
    fun withClampsToRange() {
        val params = LookParams().with(Look.SATURATION, 99f)
        assertEquals(Look.SATURATION.max, params[Look.SATURATION], 0f)
        val low = LookParams().with(Look.SATURATION, -5f)
        assertEquals(Look.SATURATION.min, low[Look.SATURATION], 0f)
    }

    @Test
    fun withDoesNotMutateOriginal() {
        val original = LookParams()
        val before = original[Look.BLOOM_AMOUNT]
        original.with(Look.BLOOM_AMOUNT, 0.1f)
        assertEquals(before, original[Look.BLOOM_AMOUNT], 0f)
    }

    @Test
    fun intensityZeroIsNeutralAndOneIsPreset() {
        val preset = LookParams().with(Look.BLOOM_AMOUNT, 1.0f)
        assertEquals(LookParams.neutral(), preset.scaledFromNeutral(0f))
        assertEquals(preset, preset.scaledFromNeutral(1f))
    }

    @Test
    fun intensityHalfwayIsHalfTheEffect() {
        val preset = LookParams().with(Look.BLOOM_AMOUNT, 1.0f)
        val half = preset.scaledFromNeutral(0.5f)
        assertEquals(0.5f, half[Look.BLOOM_AMOUNT], 1e-6f)
    }

    @Test
    fun intensityAboveOneExtrapolatesWithinRange() {
        val preset = LookParams().with(Look.BLOOM_AMOUNT, 1.0f)
        val boosted = preset.scaledFromNeutral(1.5f)
        assertEquals(1.5f, boosted[Look.BLOOM_AMOUNT], 1e-6f)
        // Extrapolation past max must still clamp.
        val clamped = preset.scaledFromNeutral(10f)
        assertEquals(Look.BLOOM_AMOUNT.max, clamped[Look.BLOOM_AMOUNT], 0f)
    }

    @Test
    fun mapRoundTripKeepsValues() {
        val params = LookParams().with(Look.WB_WARMTH, 0.4f)
        val restored = LookParams.fromMap(params.toMap())
        assertEquals(params, restored)
    }

    @Test
    fun fromMapIgnoresUnknownKeysAndUsesBase() {
        val base = LookParams().with(Look.SHARPEN, 1.2f)
        val restored = LookParams.fromMap(mapOf("notARealKey" to 3f), base)
        assertEquals(base, restored)
    }

    @Test
    fun uniformNamesMatchShaderConventions() {
        assertNotEquals("", Look.entries.first().key)
        assertEquals("exposureEv", Look.EXPOSURE_EV.key)
    }
}

class GeometryTest {

    @Test
    fun fitRectLetterboxesWideSurface() {
        // A 1200x720 surface is wider than 4:3 (1.67:1): bars left and right.
        val r = LookRenderer.fitRect(1200, 720, 4f / 3f)
        assertEquals(0f, r[0], 0f)
        assertEquals(0f, r[1], 0f)
        assertEquals((4f / 3f) / (1200f / 720f), r[2], 1e-5f)
        assertEquals(1f, r[3], 0f)
    }

    @Test
    fun fitRectPillarboxesTallSurface() {
        val r = LookRenderer.fitRect(600, 900, 4f / 3f)
        assertEquals(1f, r[2], 0f)
        assertEquals((600f / 900f) / (4f / 3f), r[3], 1e-5f)
    }

    @Test
    fun cropWindowWithoutZoomCentresAndKeepsAspect() {
        // A 4:3 source into a 4:3 output at 1x covers the whole frame.
        val c = LookRenderer.cropWindow(1280, 960, 4f / 3f, 1)
        assertEquals(0f, c[0], 1e-6f)
        assertEquals(0f, c[1], 1e-6f)
        assertEquals(1f, c[2], 1e-6f)
        assertEquals(1f, c[3], 1e-6f)
    }

    @Test
    fun cropWindowZoomShrinksAndCentres() {
        val c = LookRenderer.cropWindow(1280, 960, 4f / 3f, 2)
        assertEquals(0.5f, c[2], 1e-6f)
        assertEquals(0.5f, c[3], 1e-6f)
        assertEquals(0.25f, c[0], 1e-6f)
        assertEquals(0.25f, c[1], 1e-6f)
    }

    @Test
    fun cropWindowCoversOutputAspectFromWideSource() {
        // 16:9 source into a 4:3 output: full height, narrower width, centred.
        val c = LookRenderer.cropWindow(1920, 1080, 4f / 3f, 1)
        assertEquals(1f, c[3], 1e-6f)
        assertEquals((4f / 3f) / (1920f / 1080f), c[2], 1e-5f)
        assertEquals((1f - c[2]) / 2f, c[0], 1e-5f)
    }

    @Test
    fun cropWindowStaysInsideSource() {
        for (zoom in listOf(1, 2, 4)) {
            val c = LookRenderer.cropWindow(1280, 960, 4f / 3f, zoom)
            assertTrue(c[0] >= 0f && c[0] + c[2] <= 1.0001f)
            assertTrue(c[1] >= 0f && c[1] + c[3] <= 1.0001f)
        }
    }
}
