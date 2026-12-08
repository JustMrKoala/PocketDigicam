package com.pocketdigicam.render

/**
 * Every tunable value of the CCD look. The enum order is the storage order, so a
 * [LookParams] is a flat FloatArray that can be blended, serialised and shown as sliders.
 *
 * [neutral] is the value that turns the effect off. [default] is the baseline CCD look.
 * Presets and the intensity slider blend between neutral and a preset's values.
 */
enum class Look(
    val key: String,
    val min: Float,
    val max: Float,
    val neutral: Float,
    val default: Float,
) {
    // --- colour (step 2) ---
    SATURATION("saturation", 0f, 2f, 1f, 1.22f),
    CONTRAST("contrast", 0.5f, 1.8f, 1f, 1.12f),
    EXPOSURE_EV("exposureEv", -1f, 1f, 0f, 0.18f),
    WB_WARMTH("wbWarmth", -1f, 1f, 0f, -0.35f),
    RED_ORANGE("redOrange", 0f, 1f, 0f, 0.6f),
    BLUE_CYAN("blueCyan", 0f, 1f, 0f, 0.55f),
    GREEN_YELLOW("greenYellow", 0f, 1f, 0f, 0.45f),

    // --- dynamic range (step 3) ---
    CLIP_GAIN("clipGain", 1f, 1.6f, 1f, 1.22f),
    SHADOW_CRUSH("shadowCrush", 0f, 0.25f, 0f, 0.07f),

    // --- blooming and vertical smear (step 4) ---
    BLOOM_THRESHOLD("bloomThreshold", 0.5f, 1f, 1f, 0.84f),
    BLOOM_AMOUNT("bloomAmount", 0f, 1.5f, 0f, 0.55f),
    BLOOM_RADIUS("bloomRadius", 0.005f, 0.08f, 0.02f, 0.028f),
    SMEAR_AMOUNT("smearAmount", 0f, 1.5f, 0f, 0.6f),
    SMEAR_LENGTH("smearLength", 0.02f, 0.4f, 0.02f, 0.16f),

    // --- sensor noise (step 5) ---
    CHROMA_NOISE("chromaNoise", 0f, 0.12f, 0f, 0.03f),
    CHROMA_NOISE_SHADOW("chromaNoiseShadow", 0f, 3f, 0f, 1.6f),
    LUMA_NOISE("lumaNoise", 0f, 0.06f, 0f, 0.01f),

    // --- sharpening and lens softness (step 6) ---
    SHARPEN("sharpen", 0f, 2f, 0f, 0.7f),
    SOFTNESS("softness", 0f, 1f, 0f, 0.25f),

    // --- lens (step 7) ---
    VIGNETTE("vignette", 0f, 1f, 0f, 0.3f),
    CHROMA_AB("chromaAb", 0f, 0.02f, 0f, 0.005f),

    // --- flash simulation (flash section) ---
    FLASH_SIM("flashSim", 0f, 1f, 0f, 0f),
    FLASH_RADIUS("flashRadius", 0.2f, 0.9f, 0.45f, 0.42f),

    // --- dreamy diffusion (soft glow, faded blacks, nostalgic tone) ---
    /** Wide, soft glow that bleeds light into its surroundings, like a diffusion filter. */
    GLOW("glow", 0f, 1.5f, 0f, 0f),
    /** Reach of the glow, in frame heights. */
    GLOW_RADIUS("glowRadius", 0.01f, 0.12f, 0.04f, 0.04f),
    /** Lifts blacks and softens whites, like a faded print. */
    FADE("fade", 0f, 0.25f, 0f, 0f),
    /** Greenish shadows and creamy highlights, like old home video. */
    DREAM_TONE("dreamTone", 0f, 1f, 0f, 0f),

    // --- light streaks (fine scratches or a wiped smear on the lens window) ---
    /** Share of a light's energy diffracted into thin flares, crossing at a shallow angle. */
    STREAK("streak", 0f, 1.5f, 0f, 0f),
    /** Reach of each flare, in frame heights. */
    STREAK_LENGTH("streakLength", 0.1f, 1.2f, 0.5f, 0.5f),
    /** CCD readout smear: a faint vertical line through the whole column of a bright light. */
    CCD_SMEAR("ccdSmear", 0f, 1f, 0f, 0f),

    // --- video-only extras ---
    BLOCKINESS("blockiness", 0f, 1f, 0f, 0.35f),
    MOTION_SOFT("motionSoft", 0f, 0.4f, 0f, 0.1f),
    ;

    val index: Int get() = ordinal

    fun clamp(v: Float): Float = v.coerceIn(min, max)

    companion object {
        val count: Int = entries.size
        fun byKey(key: String): Look? = entries.firstOrNull { it.key == key }
    }
}

/** Immutable set of look values. Use [with] to derive a changed copy. */
class LookParams private constructor(private val values: FloatArray) {

    constructor() : this(FloatArray(Look.count) { Look.entries[it].default })

    operator fun get(p: Look): Float = values[p.index]

    fun with(p: Look, value: Float): LookParams {
        val copy = values.copyOf()
        copy[p.index] = p.clamp(value)
        return LookParams(copy)
    }

    /**
     * Interpolates every parameter from its neutral value towards this set. k = 0 is neutral,
     * k = 1 is this set, and values above 1 push past it (the intensity slider goes to 150%).
     */
    fun scaledFromNeutral(k: Float): LookParams = LookParams(
        FloatArray(Look.count) { i ->
            val p = Look.entries[i]
            // Written as a weighted sum so k = 0 and k = 1 return the exact end values.
            p.clamp(p.neutral * (1f - k) + values[i] * k)
        },
    )

    fun toMap(): Map<String, Float> = Look.entries.associate { it.key to values[it.index] }

    override fun equals(other: Any?): Boolean =
        other is LookParams && values.contentEquals(other.values)

    override fun hashCode(): Int = values.contentHashCode()

    companion object {
        fun neutral(): LookParams = LookParams(FloatArray(Look.count) { Look.entries[it].neutral })

        fun fromMap(map: Map<String, Float>, base: LookParams = LookParams()): LookParams {
            val values = FloatArray(Look.count) { base[Look.entries[it]] }
            for ((key, v) in map) {
                val look = Look.byKey(key) ?: continue
                values[look.index] = look.clamp(v)
            }
            return LookParams(values)
        }
    }
}
