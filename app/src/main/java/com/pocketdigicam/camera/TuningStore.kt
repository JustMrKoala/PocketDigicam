package com.pocketdigicam.camera

import android.content.Context
import com.pocketdigicam.audio.AudioParams
import com.pocketdigicam.render.Look
import com.pocketdigicam.render.LookParams

/**
 * One tunable audio value: its range, and how to read and write it on an [AudioParams].
 */
class AudioKnob(
    val key: String,
    val min: Double,
    val max: Double,
    val read: (AudioParams) -> Double,
    val write: (AudioParams, Double) -> AudioParams,
)

/** Every audio value the debug screen exposes. */
val AudioKnobs: List<AudioKnob> = listOf(
    AudioKnob("hpHz", 50.0, 400.0, { it.hpHz }) { p, v -> p.copy(hpHz = v) },
    AudioKnob("lpHz", 2000.0, 9000.0, { it.lpHz }) { p, v -> p.copy(lpHz = v) },
    AudioKnob("peakHz", 1000.0, 4000.0, { it.peakHz }) { p, v -> p.copy(peakHz = v) },
    AudioKnob("peakDb", 0.0, 8.0, { it.peakDb }) { p, v -> p.copy(peakDb = v) },
    AudioKnob("hissDb", -70.0, -30.0, { it.hissDb }) { p, v -> p.copy(hissDb = v) },
    AudioKnob("agcTargetDb", -30.0, -6.0, { it.agcTargetDb }) { p, v -> p.copy(agcTargetDb = v) },
    AudioKnob("agcMaxGainDb", 0.0, 36.0, { it.agcMaxGainDb }) { p, v -> p.copy(agcMaxGainDb = v) },
    AudioKnob("agcAttackMs", 1.0, 30.0, { it.agcAttackMs }) { p, v -> p.copy(agcAttackMs = v) },
    AudioKnob("agcReleaseMs", 50.0, 800.0, { it.agcReleaseMs }) { p, v -> p.copy(agcReleaseMs = v) },
    AudioKnob("satKnee", 0.1, 0.9, { it.satKnee }) { p, v -> p.copy(satKnee = v) },
    AudioKnob("satMix", 0.0, 1.0, { it.satMix }) { p, v -> p.copy(satMix = v) },
    AudioKnob("windAmount", 0.0, 1.0, { it.windAmount }) { p, v -> p.copy(windAmount = v) },
    AudioKnob("motorAmount", 0.0, 1.0, { it.motorAmount }) { p, v -> p.copy(motorAmount = v) },
    AudioKnob("handlingAmount", 0.0, 1.0, { it.handlingAmount }) { p, v -> p.copy(handlingAmount = v) },
    AudioKnob("outputGain", 0.0, 2.0, { it.outputGain }) { p, v -> p.copy(outputGain = v) },
)

/**
 * Debug-screen overrides, stored in SharedPreferences. A missing key means "use the preset
 * (or the built-in audio default)". Reads go straight to the store, so changes apply on the
 * next [refresh] of the camera or the next edit.
 */
class TuningStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lookOverride(look: Look): Float? =
        if (prefs.contains(LOOK_PREFIX + look.key)) prefs.getFloat(LOOK_PREFIX + look.key, look.default) else null

    fun setLookOverride(look: Look, value: Float?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(LOOK_PREFIX + look.key) else editor.putFloat(LOOK_PREFIX + look.key, look.clamp(value))
        editor.apply()
    }

    fun audioOverride(knob: AudioKnob): Double? =
        if (prefs.contains(AUDIO_PREFIX + knob.key)) prefs.getFloat(AUDIO_PREFIX + knob.key, 0f).toDouble() else null

    fun setAudioOverride(knob: AudioKnob, value: Double?) {
        val editor = prefs.edit()
        if (value == null) {
            editor.remove(AUDIO_PREFIX + knob.key)
        } else {
            editor.putFloat(AUDIO_PREFIX + knob.key, value.coerceIn(knob.min, knob.max).toFloat())
        }
        editor.apply()
    }

    /** [params] with every look override applied on top. */
    fun applyLook(params: LookParams): LookParams {
        var out = params
        for (look in Look.entries) {
            lookOverride(look)?.let { out = out.with(look, it) }
        }
        return out
    }

    /** Default audio params with every audio override applied. */
    fun audioParams(): AudioParams {
        var out = AudioParams()
        for (knob in AudioKnobs) {
            audioOverride(knob)?.let { out = knob.write(out, it) }
        }
        return out
    }

    /** Removes every override, returning to the presets and built-in defaults. */
    fun resetAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS = "pocketdigicam_tuning"
        private const val LOOK_PREFIX = "look."
        private const val AUDIO_PREFIX = "audio."

        fun of(context: Context) = TuningStore(context)
    }
}
