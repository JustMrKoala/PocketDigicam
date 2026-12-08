package com.pocketdigicam.render

/** GLSL sources. The vertex shader places a quad; fragment shaders do the per-pixel work. */
object Shaders {
    /** Shared vertex shader. uRect = (offsetX, offsetY, scaleX, scaleY) in clip space. */
    const val VERTEX = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform vec4 uRect;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos * uRect.zw + uRect.xy, 0.0, 1.0);
}
"""

    /**
     * Step 1: downscale. A 2x2 box average over the source, sampled through the crop window
     * (digital zoom and aspect-fit). Works on camera frames (external OES) and on bitmaps.
     */
    private const val RESAMPLE_BODY = """
precision highp float;
in vec2 vUv;
uniform mat4 uTexMatrix;
uniform vec4 uCrop;
uniform vec2 uTap;
out vec4 fragColor;
vec2 src(vec2 p) { return (uTexMatrix * vec4(p, 0.0, 1.0)).xy; }
void main() {
    vec2 base = uCrop.xy + vUv * uCrop.zw;
    // 4x4 grid across the output pixel (taps at ±1/8 and ±3/8 of its span), so strong
    // downscales stay smooth instead of jagged.
    vec3 c = vec3(0.0);
    for (int j = 0; j < 4; j++) {
        for (int i = 0; i < 4; i++) {
            vec2 o = (vec2(float(i), float(j)) - 1.5) * uTap;
            c += SAMPLE(src(base + o)).rgb;
        }
    }
    fragColor = vec4(c / 16.0, 1.0);
}
"""

    const val RESAMPLE_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
#define SAMPLE(uv) texture(uTex, uv)
uniform samplerExternalOES uTex;
""" + RESAMPLE_BODY

    const val RESAMPLE_2D = """#version 300 es
#define SAMPLE(uv) texture(uTex, uv)
uniform sampler2D uTex;
""" + RESAMPLE_BODY

    /**
     * Steps 2–7 and the flash simulation, applied to the downscaled frame in one pass.
     * Everything is in display-referred 0..1 RGB. Neighbourhood effects use the downscaled
     * texel size, so the look scales with output resolution.
     */
    const val LOOK = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uSrc;
uniform sampler2D uPrev;
uniform vec2 uSrcTexel;
uniform float uNoiseScale;
uniform float uFrame;
uniform float uPrevMix;

uniform float uSaturation;
uniform float uContrast;
uniform float uExposureEv;
uniform float uWbWarmth;
uniform float uRedOrange;
uniform float uBlueCyan;
uniform float uGreenYellow;
uniform float uClipGain;
uniform float uShadowCrush;

uniform float uBloomThreshold;
uniform float uBloomAmount;
uniform float uBloomRadius;
uniform float uSmearAmount;
uniform float uSmearLength;

uniform float uChromaNoise;
uniform float uChromaNoiseShadow;
uniform float uLumaNoise;

uniform float uSharpen;
uniform float uSoftness;
uniform float uVignette;
uniform float uChromaAb;

uniform float uFlashSim;
uniform float uFlashRadius;

uniform float uGlow;
uniform float uGlowRadius;
uniform float uFade;
uniform float uDreamTone;
uniform float uStreak;
uniform float uStreakLength;
uniform float uCcdSmear;
/** Flares along the two scratch axes, and the per-column smear, from the light passes. */
uniform sampler2D uFlareA;
uniform sampler2D uFlareB;
uniform sampler2D uColumn;
uniform float uEnergyScale;

// Cheap hash in [0,1); Dave Hoskins' hash without sin(), so it is stable on mobile GPUs.
float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

// Smoothly interpolated hash, scaled so its spread matches a plain hash.
float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));
    return 0.5 + (mix(mix(a, b, f.x), mix(c, d, f.x), f.y) - 0.5) * 1.6;
}

void main() {
    vec2 uv = vUv;
    vec2 d = uv - 0.5;
    // Distance in units of frame height (4:3 frame: x is scaled by 4/3). 0 at centre.
    vec2 dh = d * vec2(1.3333, 1.0);
    float rn = length(dh) / 0.8333;            // 1.0 at the corners
    vec2 ht = vec2(0.75, 1.0);                 // uv offset of one height unit

    // --- step 7a: chromatic aberration, growing toward the corners ---
    vec2 ca = d * uChromaAb * rn * rn;
    vec3 base;
    base.r = texture(uSrc, uv + ca).r;
    base.g = texture(uSrc, uv).g;
    base.b = texture(uSrc, uv - ca).b;

    // --- step 6: over-sharpen (halos) then cheap-lens softness ---
    vec2 tx = uSrcTexel;
    vec3 near4 = texture(uSrc, uv + vec2(tx.x, 0.0)).rgb
               + texture(uSrc, uv - vec2(tx.x, 0.0)).rgb
               + texture(uSrc, uv + vec2(0.0, tx.y)).rgb
               + texture(uSrc, uv - vec2(0.0, tx.y)).rgb;
    vec3 blur1 = near4 * 0.25;
    vec3 wide4 = texture(uSrc, uv + tx * 1.6).rgb
               + texture(uSrc, uv - tx * 1.6).rgb
               + texture(uSrc, uv + vec2(tx.x, -tx.y) * 1.6).rgb
               + texture(uSrc, uv + vec2(-tx.x, tx.y) * 1.6).rgb;
    vec3 blurWide = wide4 * 0.25;
    vec3 col = base + (base - blur1) * uSharpen;
    col = mix(col, mix(blur1, blurWide, 0.5), uSoftness * 0.5);

    // --- step 4: bloom (radial, bright pixels only) and vertical smear (both directions) ---
    vec3 bloom = vec3(0.0);
    for (int ring = 1; ring <= 2; ring++) {
        float rr = uBloomRadius * float(ring);
        for (int k = 0; k < 8; k++) {
            float ang = float(k) * 0.785398 + float(ring) * 0.3927;
            vec2 o = vec2(cos(ang), sin(ang)) * rr * ht;
            bloom += max(texture(uSrc, uv + o).rgb - uBloomThreshold, 0.0);
        }
    }
    bloom *= uBloomAmount / 16.0;

    vec3 smear = vec3(0.0);
    float stepY = uSmearLength / 8.0;
    for (int i = 1; i <= 8; i++) {
        float w = 1.0 - float(i) / 9.0;
        float oy = float(i) * stepY;
        vec3 a = texture(uSrc, uv + vec2(0.0, oy)).rgb;
        vec3 b = texture(uSrc, uv - vec2(0.0, oy)).rgb;
        smear += (max(a - uBloomThreshold, 0.0) + max(b - uBloomThreshold, 0.0)) * w;
    }
    smear *= uSmearAmount / 8.0;

    col += bloom + smear;

    // --- dreamy diffusion: a wide, soft average of the frame. Part of it replaces local
    // contrast (the milky look of a diffusion filter); the bright part is screened on top,
    // so highlights bleed into their surroundings ---
    if (uGlow > 0.0) {
        vec3 wide = vec3(0.0);
        for (int ring = 1; ring <= 3; ring++) {
            float rr = uGlowRadius * float(ring) / 3.0;
            for (int k = 0; k < 8; k++) {
                float ang = float(k) * 0.785398 + float(ring) * 0.5236;
                wide += texture(uSrc, uv + vec2(cos(ang), sin(ang)) * rr * ht).rgb;
            }
        }
        wide /= 24.0;
        col = mix(col, wide, clamp(uGlow * 0.3, 0.0, 0.6));
        vec3 halo = wide * smoothstep(0.55, 1.0, luma(wide)) * uGlow;
        col = 1.0 - (1.0 - clamp(col, 0.0, 1.0)) * (1.0 - clamp(halo, 0.0, 1.0));
    }

    // --- step 2: imperfect auto white balance and CCD colour bias ---
    col *= exp2(uExposureEv);
    col *= vec3(1.0 + 0.10 * uWbWarmth, 1.0, 1.0 - 0.10 * uWbWarmth);

    // --- flash simulation: lit subject, fast falloff, flat and cold ---
    if (uFlashSim > 0.0) {
        float subj = 1.0 - smoothstep(uFlashRadius * 0.6, uFlashRadius, length(dh));
        col *= mix(1.0, 1.0 + 0.6 * uFlashSim, subj);
        col *= mix(1.0, 0.55, uFlashSim * (1.0 - subj));
        col = mix(col, 0.5 + (col - 0.5) * 0.7, uFlashSim);
        col = mix(col, vec3(0.92, 0.96, 1.0) * (0.9 + 0.1 * luma(col)), uFlashSim * 0.25);
        col += uFlashSim * 0.12 * subj;
    }

    float l = luma(col);
    col = mix(vec3(l), col, uSaturation);

    float redness = clamp((col.r - max(col.g, col.b)) * 2.0, 0.0, 1.0);
    col.r *= 1.0 + uRedOrange * redness * 0.18;
    col.g *= 1.0 + uRedOrange * redness * 0.06;

    float blueness = clamp((col.b - max(col.r, col.g)) * 2.5, 0.0, 1.0);
    col.g += uBlueCyan * blueness * 0.05;
    col.b *= 1.0 - uBlueCyan * blueness * 0.04;

    float greenness = clamp((col.g - max(col.r, col.b)) * 2.0, 0.0, 1.0);
    col.r += uGreenYellow * greenness * 0.07;
    col.b *= 1.0 - uGreenYellow * greenness * 0.12;

    col = (col - 0.5) * uContrast + 0.5;

    // --- step 3: low dynamic range. Highlights clip hard, shadows crush to black ---
    col *= uClipGain;
    col = clamp((col - uShadowCrush) / (1.0 - uShadowCrush), 0.0, 1.0);

    // --- stray light. Flare and smear are extra light landing on the sensor, so they are
    // added as energy and saturate smoothly toward white (1 - e^-x) instead of clipping ---
    if (uStreak > 0.0 || uCcdSmear > 0.0) {
        vec3 extra = ((texture(uFlareA, uv).rgb + texture(uFlareB, uv).rgb) * uStreak * 1.5
                   + texture(uColumn, vec2(uv.x, 0.5)).rgb * uCcdSmear * 1.5) / uEnergyScale;
        col = 1.0 - (1.0 - clamp(col, 0.0, 1.0)) * exp(-extra);
    }

    // --- nostalgic tone: green-teal shadows, warm cream highlights ---
    if (uDreamTone > 0.0) {
        float lt = luma(col);
        col += uDreamTone * ((1.0 - lt) * (1.0 - lt) * vec3(-0.015, 0.035, 0.01)
                           + lt * lt * vec3(0.045, 0.025, -0.05));
    }

    // --- faded print: blacks lift, whites go slightly milky ---
    col = mix(vec3(uFade), vec3(1.0 - uFade * 0.35), clamp(col, 0.0, 1.0));

    // --- temporal soft motion (video): blend with last frame ---
    if (uPrevMix > 0.0) {
        col = mix(col, texture(uPrev, uv).rgb, uPrevMix);
    }

    // --- step 5: sensor noise. Chroma noise dominates, and grows in shadows ---
    // Noise lives on the sensor's pixel grid (uNoiseScale output pixels per sensor pixel) and
    // is interpolated between them, so it is as soft as the picture instead of crisp speckle.
    vec2 np = gl_FragCoord.xy / uNoiseScale;
    vec2 seed = uFrame * vec2(17.0, 31.0);
    float n1 = valueNoise(np + seed) - 0.5;
    float n2 = valueNoise(np * 1.37 + 91.7 + seed.yx) - 0.5;
    float n3 = valueNoise(np * 0.73 + 13.1 + seed * 0.5) - 0.5;
    float y0 = luma(col);
    float shadowBoost = 1.0 + uChromaNoiseShadow * pow(1.0 - clamp(y0, 0.0, 1.0), 2.0);
    vec2 cbcr = vec2(-0.1687 * col.r - 0.3313 * col.g + 0.5 * col.b,
                      0.5 * col.r - 0.4187 * col.g - 0.0813 * col.b);
    cbcr += vec2(n1, n2) * uChromaNoise * shadowBoost;
    // Shot noise plus amplified read noise: strongest in the shadows, where gain is highest.
    float y1 = y0 + n3 * uLumaNoise * (0.7 + 1.1 * (1.0 - clamp(y0, 0.0, 1.0)));
    col = vec3(y1 + 1.402 * cbcr.y,
               y1 - 0.344136 * cbcr.x - 0.714136 * cbcr.y,
               y1 + 1.772 * cbcr.x);

    // --- step 7b: light vignette ---
    col *= 1.0 - uVignette * smoothstep(0.2, 1.1, rn);

    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

    /**
     * Video-only compression look. Each 8x8 block is flattened toward its centre sample,
     * with the chroma of the block pulled to one value, the way a real encoder smears detail.
     */
    const val BLOCKS = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uSrc;
uniform vec2 uOutSize;
uniform float uBlockiness;
uniform float uFrame;

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    vec2 px = vUv * uOutSize;
    vec2 cell = floor(px / 8.0);
    vec2 centre = (cell * 8.0 + 4.0) / uOutSize;
    vec3 here = texture(uSrc, vUv).rgb;
    vec3 blk = texture(uSrc, centre).rgb;
    float yHere = dot(here, vec3(0.299, 0.587, 0.114));
    float yBlk = dot(blk, vec3(0.299, 0.587, 0.114));
    // Flatten luma toward the block mean and quantise the chroma offset per block.
    float y = mix(yHere, yBlk, uBlockiness * 0.6);
    vec3 chroma = here - vec3(yHere);
    vec3 blkChroma = blk - vec3(yBlk);
    float q = hash12(cell + uFrame * 0.37) - 0.5;
    chroma = mix(chroma, blkChroma + q * 0.03 * uBlockiness, uBlockiness * 0.7);
    fragColor = vec4(clamp(vec3(y) + chroma, 0.0, 1.0), 1.0);
}
"""

    /**
     * Light map: an estimate of how much light really hit each spot. The camera frame clips
     * at white, but a street light is many times brighter than "white". Pixels near the clip
     * point are therefore boosted steeply, so a lamp carries far more energy than a lit wall
     * that only just reaches white. Values are linear light (gamma removed). Each texel keeps
     * the brightest of a 4x4 grid so lamps a few pixels wide survive the half-size map.
     * Only spots that stand out from their surroundings get that boost: a lit wall or snow
     * that just reaches white is about as bright as white, not a light source.
     */
    const val LIGHTS = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uSrc;
uniform vec2 uSpan;
/** 1 for half-float targets; below 1 to fit the energy into an 8-bit fallback target. */
uniform float uEnergyScale;
void main() {
    vec3 m = vec3(0.0);
    for (int j = 0; j < 4; j++) {
        for (int i = 0; i < 4; i++) {
            vec2 o = (vec2(float(i), float(j)) - 1.5) * uSpan;
            m = max(m, texture(uSrc, vUv + o).rgb);
        }
    }
    // Brightest spot on a ring about 8 stage texels out. A lamp is dark all around; the edge
    // of a bright wall is not, so only real point lights stand out from it.
    float bg = 0.0;
    for (int k = 0; k < 12; k++) {
        float a = float(k) * 0.5236;
        vec3 r = texture(uSrc, vUv + vec2(cos(a), sin(a)) * uSpan * 16.0).rgb;
        bg = max(bg, max(r.r, max(r.g, r.b)));
    }
    float peak = max(m.r, max(m.g, m.b));
    float isPoint = smoothstep(0.15, 0.5, peak - bg);
    vec3 lin = pow(m, vec3(2.2));
    // Only light near the clip point flares. A clipped point light stands for up to 24x white;
    // a clipped area for about 1x, and with a small weight, so it barely flares.
    float over = smoothstep(0.82, 1.0, peak);
    float energy = over * mix(0.04, 1.0 + 23.0 * over * over, isPoint);
    fragColor = vec4(lin * energy * uEnergyScale, 1.0);
}
"""

    /**
     * One step of a light-streak blur (after Kawase). Seven taps along [uStep], weighted by
     * uAtten^(|i| * uPower). Run four times with uPower = 1, 4, 16, 64 and the step scaled the
     * same way: a long, smooth streak from few samples. Each tap's weight is per colour, red
     * reaching furthest, as diffraction from fine scratches spreads long wavelengths widest.
     */
    const val FLARE = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uSrc;
uniform vec2 uStep;
uniform float uPower;
uniform vec3 uAtten;
void main() {
    vec3 acc = vec3(0.0);
    vec3 wsum = vec3(0.0);
    for (int i = -3; i <= 3; i++) {
        vec3 w = pow(uAtten, vec3(abs(float(i)) * uPower));
        acc += w * texture(uSrc, vUv + uStep * float(i)).rgb;
        wsum += w;
    }
    fragColor = vec4(acc / wsum, 1.0);
}
"""

    /**
     * CCD smear. During readout every column shifts its charge down past the bright spots, so
     * a little of their light lands in every pixel of that column: a faint, even vertical line
     * from top to bottom. This pass sums each column of the light map into a one-row texture.
     */
    const val COLUMN = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uSrc;
void main() {
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 48; i++) {
        sum += texture(uSrc, vec2(vUv.x, (float(i) + 0.5) / 48.0)).rgb;
    }
    fragColor = vec4(sum / 48.0, 1.0);
}
"""

    /** Presents a 2D texture into the current framebuffer with a clip-space rectangle. */
    /** Diagnostic: the camera texture copied straight through, with no crop or downscale. */
    const val RAW_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
uniform samplerExternalOES uTex;
uniform mat4 uTexMatrix;
out vec4 fragColor;
void main() {
    fragColor = vec4(texture(uTex, (uTexMatrix * vec4(vUv, 0.0, 1.0)).xy).rgb, 1.0);
}
"""

    const val PRESENT_2D = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTex;
out vec4 fragColor;
void main() {
    fragColor = texture(uTex, vUv);
}
"""
}
