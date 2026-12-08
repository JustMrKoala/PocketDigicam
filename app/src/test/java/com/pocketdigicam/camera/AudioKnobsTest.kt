package com.pocketdigicam.camera

import com.pocketdigicam.audio.AudioParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioKnobsTest {
    @Test
    fun everyDefaultLiesInsideItsSliderRange() {
        val defaults = AudioParams()
        for (knob in AudioKnobs) {
            val v = knob.read(defaults)
            assertTrue("${knob.key}=$v outside ${knob.min}..${knob.max}", v in knob.min..knob.max)
        }
    }

    @Test
    fun writeThenReadRoundTrips() {
        for (knob in AudioKnobs) {
            val mid = (knob.min + knob.max) / 2
            val written = knob.write(AudioParams(), mid)
            assertEquals(knob.key, mid, knob.read(written), 1e-9)
        }
    }

    @Test
    fun knobKeysAreUnique() {
        assertEquals(AudioKnobs.size, AudioKnobs.map { it.key }.toSet().size)
    }
}
