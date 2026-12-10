package com.pocketdigicam.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private const val FS = 22050.0

class BandFilterTest {

    @Test
    fun highpassRemovesBassButKeepsSpeechBand() {
        val hp = Biquad.highpass(FS, 200.0)
        val bass = measureGain(hp, FS, 60.0)
        hp.reset()
        val mid = measureGain(hp, FS, 1000.0)
        assertTrue("60 Hz gain $bass should be well below 0.2", bass < 0.2)
        assertEquals(1.0, mid, 0.03)
    }

    @Test
    fun lowpassCutsTopEnd() {
        val lp = Biquad.lowpass(FS, 5000.0)
        val mid = measureGain(lp, FS, 1000.0)
        lp.reset()
        val high = measureGain(lp, FS, 9000.0)
        assertEquals(1.0, mid, 0.03)
        assertTrue("9 kHz gain $high should be strongly cut", high < 0.35)
    }

    @Test
    fun peakingBoostsMidBumpByRequestedGain() {
        val peak = Biquad.peaking(FS, 2600.0, 1.0, 3.5)
        val gain = measureGain(peak, FS, 2600.0)
        assertEquals(Math.pow(10.0, 3.5 / 20.0), gain, 0.05)
    }
}

class LinearResamplerTest {

    @Test
    fun halvesSampleCountFor44kTo22k() {
        val r = LinearResampler(44100, 22050)
        val input = FloatArray(44100) { sin(2 * PI * 440 * it / 44100.0).toFloat() }
        val out = FloatArray(44100)
        val written = r.process(input, input.size, out)
        assertEquals(22050.0, written.toDouble(), 3.0)
    }

    @Test
    fun keepsToneFrequencyBelowNyquist() {
        val r = LinearResampler(44100, 22050)
        val input = FloatArray(44100) { sin(2 * PI * 1000 * it / 44100.0).toFloat() }
        val out = FloatArray(44100)
        val n = r.process(input, input.size, out)
        // Zero-crossings track the 1 kHz tone at the new rate: about 2000 per second.
        var crossings = 0
        for (i in 1 until n) if ((out[i - 1] < 0) != (out[i] < 0)) crossings++
        assertEquals(2000.0, crossings.toDouble(), 20.0)
    }
}

class CheapMicChainTest {

    private fun tone(freq: Double, amp: Float, seconds: Double = 1.0): FloatArray {
        val n = (44100 * seconds).toInt()
        return FloatArray(n) { (amp * sin(2 * PI * freq * it / 44100.0)).toFloat() }
    }

    private fun run(chain: CheapMicChain, input: FloatArray): FloatArray {
        val out = FloatArray(chain.maxOutputFor(input.size))
        val buf = input.copyOf()
        val n = chain.process(buf, buf.size, out)
        return out.copyOf(n)
    }

    @Test
    fun outputRateIsTargetRate() {
        val chain = CheapMicChain(44100, 22050)
        val out = run(chain, tone(1000.0, 0.5f))
        assertEquals(22050.0, out.size.toDouble(), 3.0)
    }

    @Test
    fun outputIsBoundedAndFiniteForLoudNoise() {
        val rng = java.util.Random(7)
        val input = FloatArray(44100 * 2) { (rng.nextGaussian() * 0.9).toFloat().coerceIn(-1f, 1f) }
        val out = run(CheapMicChain(44100, 22050), input)
        for (y in out) {
            assertTrue("sample $y", y.isFinite() && abs(y) <= 1f)
        }
    }

    @Test
    fun bassIsThinnerThanMidrange() {
        // The AGC re-levels output, so compare tone amplitudes at exactly 60 Hz and 1 kHz.
        // Each tone goes through its own chain. Noise is broadband, so it does not leak into
        // the Goertzel bins. Ratio must be at least 6 dB down for the bass tone.
        val bass = toneAmplitude(run(CheapMicChain(44100, 22050), tone(60.0, 0.5f)), 22050.0, 60.0)
        val mid = toneAmplitude(run(CheapMicChain(44100, 22050), tone(1000.0, 0.5f)), 22050.0, 1000.0)
        val ratioDb = 20 * Math.log10(bass / mid)
        assertTrue("60 Hz should sit at least 6 dB under 1 kHz, was $ratioDb dB", ratioDb < -6.0)
    }

    /** Amplitude of the [freq] component, measured after the first 0.3 s of settling. */
    private fun toneAmplitude(y: FloatArray, fs: Double, freq: Double): Double {
        val start = (fs * 0.3).toInt()
        var re = 0.0
        var im = 0.0
        val n = y.size - start
        for (i in start until y.size) {
            val phase = 2 * PI * freq * i / fs
            re += y[i] * kotlin.math.cos(phase)
            im += y[i] * sin(phase)
        }
        return 2 * kotlin.math.sqrt(re * re + im * im) / n
    }

    @Test
    fun sameSeedGivesIdenticalOutput() {
        val input = tone(800.0, 0.3f, 0.5)
        val a = run(CheapMicChain(44100, 22050, seed = 42), input)
        val b = run(CheapMicChain(44100, 22050, seed = 42), input)
        assertTrue(a.contentEquals(b))
    }

    @Test
    fun hissIsAudibleInSilence() {
        val silence = FloatArray(44100)
        val out = run(CheapMicChain(44100, 22050, AudioParams(motorAmount = 0.0, handlingAmount = 0.0, windAmount = 0.0)), silence)
        // The noise floor is constant, so silence must not come out as digital zero.
        assertTrue("silence rms ${out.rms(out.size)} should show hiss", out.rms(out.size) > 1e-4)
    }

    @Test
    fun zoomMotorIsSilentUntilTheZoomMoves() {
        val noise = NoiseSource(22050, seed = 5)
        var idle = 0.0
        repeat(22050 * 3) { idle = maxOf(idle, abs(noise.motor())) }
        assertEquals("motor must be silent while the zoom is still", 0.0, idle, 0.0)

        noise.startMotor(0.5)
        var running = 0.0
        repeat(22050 / 2) { running = maxOf(running, abs(noise.motor())) }
        assertTrue("motor should whirr while zooming, peak $running", running > 0.3)

        // After it stops and spins down (well under a second), it is silent again.
        repeat(22050) { noise.motor() }
        var after = 0.0
        repeat(22050) { after = maxOf(after, abs(noise.motor())) }
        assertEquals(0.0, after, 0.0)
    }

    @Test
    fun handlingBumpsAreRareAndSoft() {
        val rate = 22050
        val noise = NoiseSource(rate, seed = 7)
        val window = rate / 20 // 50 ms
        var bumps = 0
        var wasLoud = false
        var peak = 0f
        repeat(60 * 20) {
            var energy = 0.0
            for (i in 0 until window) {
                val h = noise.handling()
                energy += h.toDouble() * h
                peak = maxOf(peak, abs(h))
            }
            val loud = kotlin.math.sqrt(energy / window) > 1e-3
            if (loud && !wasLoud) bumps++
            wasLoud = loud
        }
        // About one bump every 12 s: a minute should hold a handful, never a steady ticking.
        assertTrue("$bumps bumps in 60 s", bumps in 1..12)
        assertTrue("peak $peak should stay soft", peak < 0.1f)
    }

    private fun FloatArray.rms(count: Int): Double {
        var sum = 0.0
        val n = minOf(count, size)
        for (i in size - n until size) sum += this[i].toDouble() * this[i]
        return kotlin.math.sqrt(sum / n)
    }
}

class PumpingAgcTest {

    @Test
    fun levelsLoudInputTowardTarget() {
        val agc = PumpingAgc(22050, targetDb = -16.0, maxGainDb = 24.0, minGainDb = -18.0, attackMs = 6.0, releaseMs = 260.0)
        var last = 0f
        for (i in 0 until 22050) last = agc.process(0.5f * sin(2 * PI * 1000 * i / 22050.0).toFloat())
        // Output peaks should now be near the -16 dBFS target (0.158), not the 0.5 input.
        var peak = 0f
        for (i in 0 until 2205) peak = maxOf(peak, abs(agc.process(0.5f * sin(2 * PI * 1000 * i / 22050.0).toFloat())))
        assertTrue("peak $peak should be close to target", peak in 0.10f..0.25f)
        assertTrue(last.isFinite())
    }

    @Test
    fun quietPassagesLetGainRiseAndPump() {
        val agc = PumpingAgc(22050, targetDb = -16.0, maxGainDb = 24.0, minGainDb = -18.0, attackMs = 6.0, releaseMs = 260.0)
        // Loud tone first: gain is pulled down.
        for (i in 0 until 11025) agc.process(0.6f * sin(2 * PI * 1000 * i / 22050.0).toFloat())
        // Then near-silence: the gain must climb back, which is what lifts the hiss.
        var gainEarly = 0.0
        var gainLate = 0.0
        val probe = 0.001f
        for (i in 0 until 22050) {
            val y = agc.process(probe)
            if (i == 441) gainEarly = (y / probe).toDouble()
            if (i == 22049) gainLate = (y / probe).toDouble()
        }
        assertTrue("gain should rise during silence: early=$gainEarly late=$gainLate", gainLate > gainEarly * 2)
    }

    @Test
    fun gainStaysWithinConfiguredLimits() {
        val agc = PumpingAgc(22050, targetDb = -16.0, maxGainDb = 24.0, minGainDb = -18.0, attackMs = 6.0, releaseMs = 260.0)
        val maxLinear = Math.pow(10.0, 24.0 / 20.0)
        var worst = 0.0
        for (i in 0 until 22050) {
            val y = agc.process(0.0001f)
            worst = maxOf(worst, (y / 0.0001f).toDouble())
        }
        assertTrue("gain $worst exceeded max $maxLinear", worst <= maxLinear * 1.001)
    }
}

class SoftSaturatorTest {

    @Test
    fun isLinearBelowKnee() {
        val s = SoftSaturator(knee = 0.5, mix = 1.0)
        assertEquals(0.3f, s.process(0.3f), 1e-6f)
        assertEquals(-0.4f, s.process(-0.4f), 1e-6f)
    }

    @Test
    fun compressesPeaksMonotonicallyAndSymmetrically() {
        val s = SoftSaturator(knee = 0.5, mix = 1.0)
        assertTrue(s.process(0.8f) < 0.8f)
        assertTrue(s.process(0.9f) > s.process(0.8f))
        assertTrue(s.process(1.0f) < 1.0f)
        assertEquals(-s.process(0.85f), s.process(-0.85f), 1e-6f)
    }
}
