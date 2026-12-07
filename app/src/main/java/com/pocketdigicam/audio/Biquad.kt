package com.pocketdigicam.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Second-order IIR section (RBJ audio EQ cookbook). Double precision keeps low cutoffs stable. */
class Biquad private constructor(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun process(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = xd
        y2 = y1; y1 = y
        return y.toFloat()
    }

    fun reset() {
        x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
    }

    companion object {
        private const val Q_BUTTERWORTH = 0.70710678

        fun lowpass(sampleRate: Double, freq: Double, q: Double = Q_BUTTERWORTH): Biquad {
            val (cw, alpha) = coefficients(sampleRate, freq, q)
            val a0 = 1 + alpha
            return Biquad(
                b0 = (1 - cw) / 2 / a0,
                b1 = (1 - cw) / a0,
                b2 = (1 - cw) / 2 / a0,
                a1 = -2 * cw / a0,
                a2 = (1 - alpha) / a0,
            )
        }

        fun highpass(sampleRate: Double, freq: Double, q: Double = Q_BUTTERWORTH): Biquad {
            val (cw, alpha) = coefficients(sampleRate, freq, q)
            val a0 = 1 + alpha
            return Biquad(
                b0 = (1 + cw) / 2 / a0,
                b1 = -(1 + cw) / a0,
                b2 = (1 + cw) / 2 / a0,
                a1 = -2 * cw / a0,
                a2 = (1 - alpha) / a0,
            )
        }

        /** Peaking EQ: boosts or cuts [gainDb] around [freq]. */
        fun peaking(sampleRate: Double, freq: Double, q: Double, gainDb: Double): Biquad {
            val (cw, alpha) = coefficients(sampleRate, freq, q)
            val a = 10.0.pow(gainDb / 40.0)
            val a0 = 1 + alpha / a
            return Biquad(
                b0 = (1 + alpha * a) / a0,
                b1 = -2 * cw / a0,
                b2 = (1 - alpha * a) / a0,
                a1 = -2 * cw / a0,
                a2 = (1 - alpha / a) / a0,
            )
        }

        /** Returns (cos w0, alpha). */
        private fun coefficients(sampleRate: Double, freq: Double, q: Double): Pair<Double, Double> {
            require(freq > 0 && freq < sampleRate / 2) { "freq $freq outside (0, Nyquist)" }
            val w0 = 2 * PI * freq / sampleRate
            return cos(w0) to sin(w0) / (2 * q)
        }
    }
}

/** Effective gain (linear) of a filter at [freq], measured on a steady sine after settling. */
fun measureGain(filter: Biquad, sampleRate: Double, freq: Double, seconds: Double = 0.5): Double {
    filter.reset()
    val n = (sampleRate * seconds).toInt()
    var peak = 0.0
    for (i in 0 until n) {
        val y = filter.process(sin(2 * PI * freq * i / sampleRate).toFloat())
        if (i > n / 2) peak = maxOf(peak, abs(y.toDouble()))
    }
    return peak
}

internal fun linearFromDb(db: Double): Double = 10.0.pow(db / 20.0)
