package com.pocketdigicam.camera

import com.pocketdigicam.render.Look
import com.pocketdigicam.render.LookParams
import kotlin.math.max

/**
 * A camera model. Names are invented. [base] is the look at full strength; the intensity
 * slider scales it from neutral. Pure Kotlin so the values can be unit-tested.
 */
data class PresetSpec(
    val id: String,
    val name: String,
    val blurb: String,
    val base: LookParams,
    val photoWidth: Int,
    val photoHeight: Int,
    val jpegQuality: Int,
    val stampByDefault: Boolean,
    /** Relative size of the date stamp (1 = standard). */
    val stampScale: Float,
    /** Strength of the simulated cheap flash when a flash or torch is active. */
    val flashStrength: Float,
    val defaultVideoWidth: Int,
    val defaultVideoHeight: Int,
    val defaultVideoFps: Int,
    /**
     * Working resolution as a fraction of the output (1 = full detail). Below 1 the picture is
     * softened by a small sensor's worth of detail before the look, like old home video.
     */
    val detail: Float = 1f,
)

/** What a preset produces for a given intensity and lo-res setting. */
data class ResolvedLook(
    val look: LookParams,
    val jpegQuality: Int,
    /** Input is downscaled to this fraction before the look (1 = full detail). */
    val loResFactor: Float,
)

object Presets {
    val all: List<PresetSpec> = listOf(
        PresetSpec(
            id = "daydream_dv",
            name = "Daydream DV",
            blurb = "Soft, hazy and faded, like old home video",
            base = lookOf(
                Look.SATURATION to 0.88f,
                Look.CONTRAST to 0.92f,
                Look.EXPOSURE_EV to 0.12f,
                Look.WB_WARMTH to 0.25f,
                Look.RED_ORANGE to 0.3f,
                Look.BLUE_CYAN to 0.25f,
                Look.GREEN_YELLOW to 0.7f,
                Look.CLIP_GAIN to 1.12f,
                Look.BLOOM_THRESHOLD to 0.72f,
                Look.BLOOM_AMOUNT to 0.6f,
                Look.BLOOM_RADIUS to 0.04f,
                Look.SMEAR_AMOUNT to 0.15f,
                Look.CHROMA_NOISE to 0.012f,
                Look.LUMA_NOISE to 0.012f,
                Look.SOFTNESS to 0.8f,
                Look.VIGNETTE to 0.3f,
                Look.CHROMA_AB to 0.004f,
                Look.GLOW to 0.65f,
                Look.GLOW_RADIUS to 0.05f,
                Look.FADE to 0.06f,
                Look.DREAM_TONE to 0.7f,
                Look.BLOCKINESS to 0.3f,
                Look.MOTION_SOFT to 0.2f,
            ),
            photoWidth = 1280,
            photoHeight = 960,
            jpegQuality = 70,
            stampByDefault = false,
            stampScale = 1f,
            flashStrength = 0.6f,
            defaultVideoWidth = 640,
            defaultVideoHeight = 480,
            defaultVideoFps = 30,
            detail = 0.45f,
        ),
        PresetSpec(
            id = "silvershot_2mp",
            name = "SilverShot 2MP",
            blurb = "Bright and saturated, harsh flash",
            base = lookOf(
                Look.SATURATION to 1.35f,
                Look.CONTRAST to 1.18f,
                Look.EXPOSURE_EV to 0.3f,
                Look.WB_WARMTH to -0.2f,
                Look.RED_ORANGE to 0.8f,
                Look.BLUE_CYAN to 0.6f,
                Look.GREEN_YELLOW to 0.5f,
                Look.CLIP_GAIN to 1.35f,
                Look.SHADOW_CRUSH to 0.09f,
                Look.BLOOM_THRESHOLD to 0.8f,
                Look.BLOOM_AMOUNT to 0.75f,
                Look.SMEAR_AMOUNT to 0.7f,
                Look.SHARPEN to 0.6f,
                Look.CHROMA_NOISE to 0.025f,
                Look.VIGNETTE to 0.25f,
                Look.CHROMA_AB to 0.006f,
            ),
            photoWidth = 1600,
            photoHeight = 1200,
            jpegQuality = 72,
            stampByDefault = false,
            stampScale = 1f,
            flashStrength = 1.0f,
            defaultVideoWidth = 640,
            defaultVideoHeight = 480,
            defaultVideoFps = 30,
        ),
        PresetSpec(
            id = "pocket_3_2",
            name = "Pocket 3.2",
            blurb = "Cooler and sharper, more noise",
            base = lookOf(
                Look.SATURATION to 1.12f,
                Look.CONTRAST to 1.2f,
                Look.EXPOSURE_EV to 0.1f,
                Look.WB_WARMTH to -0.7f,
                Look.RED_ORANGE to 0.5f,
                Look.BLUE_CYAN to 0.9f,
                Look.GREEN_YELLOW to 0.3f,
                Look.CLIP_GAIN to 1.2f,
                Look.SHADOW_CRUSH to 0.06f,
                Look.BLOOM_AMOUNT to 0.5f,
                Look.SMEAR_AMOUNT to 0.5f,
                Look.SHARPEN to 1.2f,
                Look.SOFTNESS to 0.3f,
                Look.CHROMA_NOISE to 0.05f,
                Look.CHROMA_NOISE_SHADOW to 2.2f,
                Look.LUMA_NOISE to 0.015f,
                Look.VIGNETTE to 0.35f,
                Look.CHROMA_AB to 0.009f,
            ),
            photoWidth = 2048,
            photoHeight = 1536,
            jpegQuality = 68,
            stampByDefault = false,
            stampScale = 1f,
            flashStrength = 0.6f,
            defaultVideoWidth = 640,
            defaultVideoHeight = 480,
            defaultVideoFps = 30,
        ),
        PresetSpec(
            id = "party_cam",
            name = "Party Cam",
            blurb = "Warm, heavy flash, big date stamp",
            base = lookOf(
                Look.SATURATION to 1.4f,
                Look.CONTRAST to 1.1f,
                Look.EXPOSURE_EV to 0.25f,
                Look.WB_WARMTH to 0.7f,
                Look.RED_ORANGE to 0.9f,
                Look.BLUE_CYAN to 0.2f,
                Look.GREEN_YELLOW to 0.7f,
                Look.CLIP_GAIN to 1.4f,
                Look.SHADOW_CRUSH to 0.1f,
                Look.BLOOM_AMOUNT to 1.0f,
                Look.BLOOM_RADIUS to 0.04f,
                Look.SMEAR_AMOUNT to 0.9f,
                Look.SHARPEN to 0.5f,
                Look.CHROMA_NOISE to 0.03f,
                Look.VIGNETTE to 0.4f,
                Look.CHROMA_AB to 0.007f,
            ),
            photoWidth = 1600,
            photoHeight = 1200,
            jpegQuality = 65,
            stampByDefault = true,
            stampScale = 1.3f,
            flashStrength = 1.0f,
            defaultVideoWidth = 640,
            defaultVideoHeight = 480,
            defaultVideoFps = 30,
        ),
        PresetSpec(
            id = "lofi_1_3",
            name = "LoFi 1.3",
            blurb = "1.3MP, very crunchy, 320x240 video",
            base = lookOf(
                Look.SATURATION to 1.25f,
                Look.CONTRAST to 1.3f,
                Look.EXPOSURE_EV to 0.15f,
                Look.WB_WARMTH to -0.1f,
                Look.RED_ORANGE to 0.7f,
                Look.BLUE_CYAN to 0.7f,
                Look.GREEN_YELLOW to 0.6f,
                Look.CLIP_GAIN to 1.3f,
                Look.SHADOW_CRUSH to 0.12f,
                Look.BLOOM_THRESHOLD to 0.78f,
                Look.BLOOM_AMOUNT to 0.9f,
                Look.SMEAR_AMOUNT to 0.8f,
                Look.SHARPEN to 0.9f,
                Look.SOFTNESS to 0.5f,
                Look.CHROMA_NOISE to 0.06f,
                Look.CHROMA_NOISE_SHADOW to 2.5f,
                Look.LUMA_NOISE to 0.02f,
                Look.VIGNETTE to 0.45f,
                Look.CHROMA_AB to 0.012f,
                Look.BLOCKINESS to 0.35f,
            ),
            photoWidth = 1280,
            photoHeight = 960,
            jpegQuality = 62,
            stampByDefault = false,
            stampScale = 1f,
            flashStrength = 0.9f,
            defaultVideoWidth = 320,
            defaultVideoHeight = 240,
            defaultVideoFps = 15,
        ),
        PresetSpec(
            id = "midnight_ccd",
            name = "Midnight CCD",
            blurb = "Grey, grainy night shots with streaking lights",
            base = lookOf(
                Look.SATURATION to 0.12f,
                Look.CONTRAST to 0.82f,
                Look.EXPOSURE_EV to 0.35f,
                Look.WB_WARMTH to -0.15f,
                Look.CLIP_GAIN to 1.1f,
                Look.BLOOM_THRESHOLD to 0.8f,
                Look.BLOOM_AMOUNT to 0.7f,
                Look.BLOOM_RADIUS to 0.025f,
                Look.LUMA_NOISE to 0.035f,
                Look.CHROMA_NOISE to 0.01f,
                Look.SOFTNESS to 0.7f,
                Look.VIGNETTE to 0.35f,
                Look.GLOW to 0.35f,
                Look.GLOW_RADIUS to 0.04f,
                Look.FADE to 0.1f,
                Look.STREAK to 1.0f,
                Look.STREAK_LENGTH to 0.6f,
                Look.CCD_SMEAR to 0.12f,
                Look.BLOCKINESS to 0.3f,
                Look.MOTION_SOFT to 0.25f,
            ),
            photoWidth = 1280,
            photoHeight = 960,
            jpegQuality = 66,
            stampByDefault = false,
            stampScale = 1f,
            flashStrength = 0.5f,
            defaultVideoWidth = 640,
            defaultVideoHeight = 480,
            defaultVideoFps = 15,
            detail = 0.45f,
        ),
    )

    fun byId(id: String): PresetSpec = all.firstOrNull { it.id == id } ?: all.first()
}

/**
 * Applies the intensity slider and the lo-res toggle.
 * intensity: 0 = neutral, 1 = preset as designed, up to 1.5 pushes past it.
 * lo-res adds JPEG and chroma-noise damage, halves the working resolution and adds blockiness.
 */
fun PresetSpec.resolve(intensity: Float, loRes: Boolean): ResolvedLook {
    var look = base.scaledFromNeutral(intensity.coerceIn(0f, 1.5f))
    var quality = jpegQuality
    var factor = detail
    if (loRes) {
        quality = max(30, quality - 15)
        look = look
            .with(Look.CHROMA_NOISE, look[Look.CHROMA_NOISE] + 0.03f)
            .with(Look.LUMA_NOISE, look[Look.LUMA_NOISE] + 0.01f)
            .with(Look.BLOCKINESS, max(look[Look.BLOCKINESS], 0.3f))
        factor = detail * 0.5f
    }
    return ResolvedLook(look, quality, factor)
}

private fun lookOf(vararg pairs: Pair<Look, Float>): LookParams =
    pairs.fold(LookParams.neutral()) { acc, (key, value) -> acc.with(key, value) }
