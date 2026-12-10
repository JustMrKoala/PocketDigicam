package com.pocketdigicam.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Tunable values for the tiny-mic sound. Defaults are the baseline; presets and the debug
 * screen change them. Levels are linear unless the name ends in Db.
 */
data class AudioParams(
    val hpHz: Double = 200.0,
    val lpHz: Double = 5000.0,
    /** Mid "tin" bump that makes small mics sound nasal. */
    val peakHz: Double = 2600.0,
    val peakDb: Double = 3.5,
    /** Constant noise floor before the AGC, so it rises when the AGC opens up. */
    val hissDb: Double = -50.0,
    val agcTargetDb: Double = -16.0,
    val agcMaxGainDb: Double = 24.0,
    val agcMinGainDb: Double = -18.0,
    val agcAttackMs: Double = 6.0,
    val agcReleaseMs: Double = 260.0,
    /** Soft-clip knee (0..1 of full scale) and how much of the saturated signal is mixed in. */
    val satKnee: Double = 0.5,
    val satMix: Double = 0.6,
    /** Outdoor rumble. Re-adds low frequencies the band-pass removes, so wind is exaggerated. */
    val windAmount: Double = 0.35,
    /** Level of the zoom motor's whirr. It only sounds while the zoom moves (see [CheapMicChain.zoomMotor]). */
    val motorAmount: Double = 0.5,
    /** Clicks and thumps when the camera is handled. */
    val handlingAmount: Double = 0.5,
    val outputGain: Double = 1.0,
)

/**
 * Converts mono float PCM at [sourceRate] to [targetRate] (16 or 22.05 kHz) with the early
 * digicam mic character. Stream-friendly: call [process] for consecutive blocks.
 *
 * Order: anti-alias + resample → band-pass 200 Hz–5 kHz with a mid bump → wind rumble,
 * hiss, motor and handling noise → pumping AGC → soft saturation → output gain.
 */
class CheapMicChain(
    sourceRate: Int,
    private val targetRate: Int,
    private val params: AudioParams = AudioParams(),
    seed: Int = 0x2003,
) {
    private val sourceD = sourceRate.toDouble()
    private val targetD = targetRate.toDouble()
    private val antiAlias = Biquad.lowpass(sourceD, min(5500.0, targetD * 0.45))
    private val resampler = LinearResampler(sourceRate, targetRate)
    private val hp1 = Biquad.highpass(targetD, params.hpHz)
    private val hp2 = Biquad.highpass(targetD, params.hpHz)
    private val lp1 = Biquad.lowpass(targetD, params.lpHz)
    private val lp2 = Biquad.lowpass(targetD, params.lpHz)
    private val peak = Biquad.peaking(targetD, params.peakHz, 1.0, params.peakDb)
    private val windSplit = Biquad.lowpass(targetD, 180.0)
    private val noise = NoiseSource(targetRate, seed)
    private val agc = PumpingAgc(
        targetRate,
        targetDb = params.agcTargetDb,
        maxGainDb = params.agcMaxGainDb,
        minGainDb = params.agcMinGainDb,
        attackMs = params.agcAttackMs,
        releaseMs = params.agcReleaseMs,
    )
    private val saturator = SoftSaturator(params.satKnee, params.satMix)
    private val hissLinear = linearFromDb(params.hissDb).toFloat()
    private val outGain = params.outputGain.toFloat()

    private var filtered = FloatArray(0)
    private var resampled = FloatArray(0)

    /** Upper bound on the output count for [inputCount] input samples. */
    fun maxOutputFor(inputCount: Int): Int =
        (inputCount.toLong() * targetRate / sourceD.toLong() + 2).toInt()

    /**
     * Processes [count] input samples and writes mono output into [out]. Returns the number of
     * output samples written. [out] must hold at least [maxOutputFor] samples. [input] is not modified.
     */
    fun process(input: FloatArray, count: Int, out: FloatArray): Int {
        if (filtered.size < count) filtered = FloatArray(count)
        for (i in 0 until count) filtered[i] = antiAlias.process(input[i])
        if (resampled.size < maxOutputFor(count)) resampled = FloatArray(maxOutputFor(count))
        val n = resampler.process(filtered, count, resampled)

        var written = 0
        for (i in 0 until n) {
            val x = resampled[i]
            var y = hp2.process(hp1.process(x))
            y = peak.process(y)
            y = lp2.process(lp1.process(y))

            // Wind: rumble is brown noise whose level follows the low-band energy, so gusts and
            // bass both trigger it. The programme's own bass is never re-added.
            val lowBand = windSplit.process(x)
            y += (params.windAmount * noise.rumble(lowBand)).toFloat()

            // Noise sources go in before the AGC so they pump with the programme.
            y += hissLinear * noise.white()
            y += (params.motorAmount * 0.02 * noise.motor()).toFloat()
            y += (params.handlingAmount * noise.handling()).toFloat()

            y = agc.process(y)
            y = saturator.process(y)
            out[written++] = (y * outGain).coerceIn(-1f, 1f)
        }
        return written
    }

    /** The zoom motor runs for a moment, as when the zoom lever is pressed. Call on the processing thread. */
    fun zoomMotor(seconds: Double = 0.6) = noise.startMotor(seconds)

    fun reset() {
        antiAlias.reset(); resampler.reset()
        hp1.reset(); hp2.reset(); lp1.reset(); lp2.reset(); peak.reset(); windSplit.reset()
        agc.reset()
    }
}

/** Streaming linear-interpolation resampler. Fine for speech after the anti-alias filter. */
class LinearResampler(sourceRate: Int, targetRate: Int) {
    private val ratio = sourceRate.toDouble() / targetRate
    private var prev = 0f
    private var haveRef = false
    private var nextT = 0.0
    private var index = 0L

    fun process(input: FloatArray, count: Int, out: FloatArray): Int {
        var written = 0
        for (i in 0 until count) {
            val x = input[i]
            if (haveRef) {
                // Output instants that fall between source sample index-1 and index.
                while (nextT < index) {
                    val frac = (nextT - (index - 1)).toFloat()
                    out[written++] = prev + (x - prev) * frac
                    nextT += ratio
                }
            }
            prev = x
            haveRef = true
            index++
        }
        return written
    }

    fun reset() {
        prev = 0f; haveRef = false; nextT = 0.0; index = 0
    }
}

/**
 * Hiss, wind gusts, motor whirr and handling clicks. Uses a small xorshift generator so output
 * is reproducible for a given seed (the unit tests rely on that).
 */
class NoiseSource(private val sampleRate: Int, seed: Int) {
    private var state = if (seed == 0) 0x9E3779B9.toInt() else seed
    private var t = 0L
    private var brown = 0f
    private var burst = 0f
    private var burstDecay = exp(-1.0 / (0.015 * sampleRate))

    private fun nextUnit(): Float {
        var x = state
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        state = x
        return (x.toLong() and 0xFFFFFFFFL).toFloat() / 4294967295f * 2f - 1f
    }

    /** White noise in [-1, 1]. */
    fun white(): Float = nextUnit()

    private var lowEnv = 0f

    /**
     * Wind rumble. Brown noise (a leaky integrator, so mostly sub-200 Hz) scaled by a follower
     * of [lowBand] energy plus a slow gust LFO. The follower makes it exaggerated: any bass or
     * handling thump opens it up. The carrier is noise, never the programme itself.
     */
    fun rumble(lowBand: Float): Float {
        t++
        brown += nextUnit() * 0.02f - brown * 0.002f
        val level = abs(lowBand)
        lowEnv += (level - lowEnv) * (if (level > lowEnv) 0.01f else 0.0005f)
        val gust = 0.5 + 0.5 * sin(2 * PI * 0.4 * t / sampleRate) * sin(2 * PI * 0.13 * t / sampleRate)
        return brown * (1.2f * lowEnv + 0.25f * gust.toFloat())
    }

    private var motorSamplesLeft = 0
    private var motorEnv = 0.0
    private var motorPhase = 0.0
    private val motorRamp = exp(-1.0 / (0.025 * sampleRate))

    /** Runs the zoom motor for [seconds]: it spins up, whirrs, then spins down. */
    fun startMotor(seconds: Double) {
        motorSamplesLeft = (seconds * sampleRate).toInt()
    }

    /**
     * Zoom motor: silent unless [startMotor] was called. A small DC motor buzzes at its
     * commutation rate with a gear whine above it; the speed wobbles a little under load.
     * The level ramps over about 25 ms, so it starts and stops like a motor, not a switch.
     */
    fun motor(): Double {
        val target = if (motorSamplesLeft > 0) 1.0 else 0.0
        if (motorSamplesLeft > 0) motorSamplesLeft--
        motorEnv = target + (motorEnv - target) * motorRamp
        if (motorEnv < 1e-4) return 0.0
        val time = t.toDouble() / sampleRate
        val speed = 0.85 + 0.15 * motorEnv + 0.03 * sin(2 * PI * 7.0 * time)
        motorPhase += 2 * PI * 190.0 * speed / sampleRate
        if (motorPhase > 2 * PI) motorPhase -= 2 * PI
        val buzz = sin(motorPhase) + 0.6 * sin(2 * motorPhase) + 0.35 * sin(3 * motorPhase)
        val whine = 0.25 * sin(6 * motorPhase)
        return motorEnv * (0.5 * (buzz + whine) + 0.15 * nextUnit())
    }

    /** Chance per sample of a handling bump: on average one every [HANDLING_INTERVAL_S] seconds. */
    private val bumpChance = 1.0 / (HANDLING_INTERVAL_S * sampleRate)
    private var thump = 0f

    /**
     * Rare, soft handling bumps, as from fingers shifting on the body. Each is a short burst of
     * low-passed noise, so it reads as a dull thump rather than a sharp tick.
     */
    fun handling(): Float {
        if (burst < 0.001f && ((nextUnit() + 1.0) * 0.5) < bumpChance) {
            burst = 0.10f + 0.10f * abs(nextUnit())
        }
        burst *= burstDecay.toFloat()
        // One-pole low-pass (~400 Hz) keeps the bump dull.
        thump += (burst * nextUnit() - thump) * THUMP_SMOOTH
        return thump
    }

    private companion object {
        const val HANDLING_INTERVAL_S = 12.0
        const val THUMP_SMOOTH = 0.1f
    }
}

/** Compresses loudness with audible pumping: loud sounds duck the gain, quiet passages let it rise. */
class PumpingAgc(
    sampleRate: Int,
    targetDb: Double,
    maxGainDb: Double,
    minGainDb: Double,
    attackMs: Double,
    releaseMs: Double,
) {
    private val target = linearFromDb(targetDb).toFloat()
    private val maxGain = linearFromDb(maxGainDb).toFloat()
    private val minGain = linearFromDb(minGainDb).toFloat()
    private val envAttack = coefficient(sampleRate, attackMs)
    private val envRelease = coefficient(sampleRate, releaseMs)
    private val gainFall = coefficient(sampleRate, attackMs)
    private val gainRise = coefficient(sampleRate, releaseMs * 1.5)
    private var env = 0f
    private var gain = 1f

    fun process(x: Float): Float {
        val level = abs(x)
        env = if (level > env) envAttack * env + (1 - envAttack) * level
        else envRelease * env + (1 - envRelease) * level
        val wanted = (target / max(env, 1e-5f)).coerceIn(minGain, maxGain)
        val k = if (wanted < gain) gainFall else gainRise
        gain = k * gain + (1 - k) * wanted
        return x * gain
    }

    fun reset() {
        env = 0f; gain = 1f
    }

    private companion object {
        fun coefficient(sampleRate: Int, ms: Double): Float =
            exp(-1.0 / (sampleRate * ms / 1000.0)).toFloat()
    }
}

/** Soft clip above [knee]. Linear below it, and continuous in slope at the knee. */
class SoftSaturator(private val knee: Double, private val mix: Double) {
    private val k = knee.toFloat()
    private val m = mix.toFloat()

    fun process(x: Float): Float {
        val a = abs(x)
        if (a <= k) return x
        val over = (a - k) / (1 - k)
        val shaped = k + (1 - k) * tanh(over)
        val saturated = if (x < 0) -shaped else shaped
        return x + (saturated - x) * m
    }
}
