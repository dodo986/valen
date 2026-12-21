/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import androidx.compose.ui.graphics.RenderEffect

/**
 * SkSL / AGSL runtime shader for the nocturnal bedroom backdrop (`room_bg.webp`).
 *
 * Drives two synchronized physical effects in a single pass:
 * 1. Gentle multi-octave cloth wind inside `curtainBounds`, pinned at the top rod and growing
 *    toward the hem, with derivative-based fold shading and breathing cool moonlight at the seam.
 * 2. Grain-preserving dynamic CRT light spill bouncing onto the dark walnut desk, adjacent
 *    curtain folds, and matte plaster wall in the playing track's settled colour.
 */
internal const val RoomBackdropShaderSrc = """
uniform shader content;
uniform float2 size;
uniform float time;
uniform float4 curtainBounds;
uniform float curtainSeamX;
uniform float2 spillOrigin;
uniform float2 deskOrigin;
uniform float4 spillColor;
uniform float flicker;

half4 main(float2 p) {
    if (p.x < 0.0 || p.y < 0.0 || p.x > size.x || p.y > size.y) {
        return half4(0.0, 0.0, 0.0, 0.0);
    }
    float2 uv = p / max(size, float2(1.0));
    float2 sampleP = p;

    // 1. Cloth wind confined strictly to closed curtains on the left above the desk
    float cx = smoothstep(curtainBounds.x - 0.01, curtainBounds.x + 0.02, uv.x)
             * (1.0 - smoothstep(curtainBounds.z - 0.045, curtainBounds.z + 0.012, uv.x));
    float cy = smoothstep(curtainBounds.y, curtainBounds.y + 0.10, uv.y)
             * (1.0 - smoothstep(curtainBounds.w - 0.06, curtainBounds.w + 0.015, uv.y));
    float clothMask = cx * cy;

    float wave1 = sin(uv.y * 5.2 - time * 1.15 + uv.x * 16.0);
    float wave2 = sin(uv.y * 9.8 - time * 1.85 + uv.x * 27.0 + 1.4);
    float sway = (wave1 * 0.65 + wave2 * 0.35) * clothMask;
    float gust = 0.62 + 0.38 * sin(time * 0.38 + uv.y * 1.8);
    sampleP.x += sway * gust * (size.x * 0.0048);
    sampleP.y += wave2 * clothMask * gust * (size.y * 0.0012);

    half4 col = content.eval(clamp(sampleP, float2(0.0), size - float2(1.0)));
    float3 rgb = float3(col.rgb);

    // Subtle fold crease lighting modulation so moving cloth feels volumetric
    float dWave = cos(uv.y * 5.2 - time * 1.15 + uv.x * 16.0) * 0.65
                + cos(uv.y * 9.8 - time * 1.85 + uv.x * 27.0 + 1.4) * 0.35;
    rgb *= 1.0 + dWave * clothMask * gust * 0.075;

    // Quiet breathing cool moonlight glow along the parted curtain seam
    float seamD = (uv.x - curtainSeamX) / 0.042;
    float seam = exp(-(seamD * seamD))
               * (1.0 - smoothstep(curtainBounds.w - 0.10, curtainBounds.w + 0.02, uv.y))
               * smoothstep(0.0, 0.10, uv.y);
    float moonBreath = 0.85 + 0.15 * sin(time * 0.44);
    rgb += float3(0.030, 0.044, 0.074) * seam * moonBreath;

    // 2. Subtle atmospheric room/wall veil (the primary desk & prop bounce comes from raytraced room_spill_map)
    float luma = dot(rgb, float3(0.299, 0.587, 0.114));
    float strength = spillColor.a * (1.0 + flicker * 0.14);

    // Subtle rim bounce kissing the right-side edge of the curtains
    float2 dCurtain = (uv - float2(curtainBounds.z - 0.03, 0.46)) / float2(0.14, 0.26);
    float curtainRim = exp(-dot(dCurtain, dCurtain) * 1.35) * (1.0 - smoothstep(curtainBounds.z - 0.01, curtainBounds.z + 0.04, uv.x));
    rgb += spillColor.rgb * curtainRim * strength * (0.24 + 1.10 * luma) * 0.28;

    // Soft quiet ambient wall halo behind the TV
    float2 dWall = (uv - spillOrigin) / float2(0.36, 0.34);
    float wallGlow = exp(-dot(dWall, dWall) * 1.25);
    rgb += spillColor.rgb * wallGlow * strength * 0.11;

    return half4(half3(clamp(rgb, 0.0, 1.0)), 1.0);
}
"""

/**
 * SkSL / AGSL runtime shader for the live CRT tube inside the bezel cutout.
 *
 * Applies subtle convex barrel curvature, fine horizontal scanlines, RGB aperture-grille
 * micro-texture, calm refresh hum, power-on horizontal beam expansion, pause dimming, and
 * VHS tracking jitter + snow static burst during track skips.
 */
internal const val CrtTubeShaderSrc = """
uniform shader content;
uniform float2 size;
uniform float time;
uniform float power;
uniform float lit;
uniform float staticAmount;

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
}

half4 main(float2 p) {
    if (p.x < 0.0 || p.y < 0.0 || p.x > size.x || p.y > size.y) {
        return half4(0.0, 0.0, 0.0, 0.0);
    }
    float2 uv = p / max(size, float2(1.0));
    float2 c = uv * 2.0 - 1.0;

    // CRT horizontal-beam power-on collapse/expansion
    float pAcross = clamp(power / 0.28, 0.0, 1.0);
    float pOpen = clamp((power - 0.22) / 0.78, 0.0, 1.0);
    float openH = max(0.014, pOpen * pOpen * (3.0 - 2.0 * pOpen));
    float openW = max(0.02, pAcross);
    float insideX = 1.0 - smoothstep(openW - 0.02, openW + 0.01, abs(c.x));
    float insideY = 1.0 - smoothstep(openH - 0.015, openH + 0.012, abs(c.y));

    if (power <= 0.005) {
        return half4(0.035, 0.035, 0.047, 1.0);
    }

    // Gentle convex barrel distortion (keeps artwork and lyrics crisp & readable)
    float2 cc = float2(c.x / max(openW, 0.01), c.y / max(openH, 0.01));
    float r2 = dot(cc, cc);
    float2 warped = cc * (1.0 + 0.046 * r2);
    float2 suv = warped * 0.5 + 0.5;

    // VHS tracking wobble band during track skips
    float band = smoothstep(0.0, 0.12, abs(fract(suv.y + time * 1.9) - 0.5));
    float jitter = (hash(float2(floor(suv.y * 42.0), floor(time * 24.0))) - 0.5) * 0.045 * staticAmount * (1.0 - band * 0.55);
    float2 jUv = float2(clamp(suv.x + jitter, 0.0, 1.0), clamp(suv.y, 0.0, 1.0));

    float2 sampleBase = jUv * size;
    float chroma = (0.0022 + 0.0085 * staticAmount) * size.x;
    half4 rCol = content.eval(clamp(sampleBase + float2(chroma, 0.0), float2(0.0), size - float2(1.0)));
    half4 gCol = content.eval(clamp(sampleBase, float2(0.0), size - float2(1.0)));
    half4 bCol = content.eval(clamp(sampleBase - float2(chroma, 0.0), float2(0.0), size - float2(1.0)));
    float3 rgb = float3(rCol.r, gCol.g, bCol.b);

    // Fine scanlines & subtle aperture grille
    float sc = cos(suv.y * size.y * 1.65);
    float scan = 0.90 + 0.10 * (sc * sc);
    float gx = suv.x * size.x * 2.094;
    float3 grille = float3(
        0.965 + 0.035 * cos(gx),
        0.965 + 0.035 * cos(gx + 2.094),
        0.965 + 0.035 * cos(gx + 4.188)
    );
    rgb *= scan * grille;

    // Subtle slow refresh wave while lit
    float hum = 0.97 + 0.03 * sin(suv.y * 6.283 - time * 1.65);
    rgb *= hum;

    // Pause lights-down with gentle desaturation
    float g = dot(rgb, float3(0.299, 0.587, 0.114));
    float sat = mix(0.62, 1.0, clamp((lit - 0.34) / 0.66, 0.0, 1.0));
    rgb = mix(float3(g), rgb, sat) * lit;

    // Track-change snow static burst
    if (staticAmount > 0.005) {
        float n = hash(float2(floor(p.x * 0.5), floor(p.y * 0.5)) + float2(time * 91.0, time * 37.0));
        float rollLine = step(0.96, sin(suv.y * 18.0 - time * 26.0));
        float snow = mix(n * 0.85, 0.92, rollLine * 0.55);
        rgb = mix(rgb, float3(snow), staticAmount * 0.68);
    }

    // Power-on center line flash
    float flare = (1.0 - pOpen) * exp(-abs(c.y) * 28.0) * 1.15;
    rgb += float3(0.92, 0.95, 1.0) * flare * insideX;

    // Soft curved corner vignette
    float vig = 1.0 - 0.36 * smoothstep(0.55, 1.45, r2);
    rgb *= vig;

    float mask = insideX * insideY;
    float3 off = float3(0.035, 0.035, 0.047);
    float3 finalRgb = mix(off, clamp(rgb, 0.0, 1.0), mask);
    return half4(half3(finalRgb), 1.0);
}
"""

internal interface RoomBackdropEffect {
    fun apply(
        width: Float,
        height: Float,
        time: Float,
        curtainX0: Float,
        curtainY0: Float,
        curtainX1: Float,
        curtainY1: Float,
        curtainSeamX: Float,
        spillX: Float,
        spillY: Float,
        deskX: Float,
        deskY: Float,
        spillR: Float,
        spillG: Float,
        spillB: Float,
        spillA: Float,
        flicker: Float,
    ): RenderEffect?
}

internal interface CrtTubeEffect {
    fun apply(
        width: Float,
        height: Float,
        time: Float,
        power: Float,
        lit: Float,
        staticAmount: Float,
    ): RenderEffect?
}

internal expect object RoomShaders {
    val supported: Boolean
    fun backdrop(): RoomBackdropEffect?
    fun tube(): CrtTubeEffect?
}
