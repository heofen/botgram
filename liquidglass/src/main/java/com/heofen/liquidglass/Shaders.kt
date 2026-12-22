package com.heofen.liquidglass

/**
 * Fixed AGSL shaders for `:liquidglass` (API 33+).
 *
 * Fixes vs `io.github.kyant0:backdrop:1.0.6`:
 * - Uses `centeredCoord` in `radiusAt(...)` so asymmetric corner shapes work accurately.
 * - Guards all `normalize`, `sqrt`, and `pow` operations against NaN / zero division.
 * - Uses true shape corner radius for gradient normals (`min(radius * bevelFactor, minHalf)`).
 * - Replaces 7-tap quadrant-flipping dispersion with a fast 3-tap radial premul-safe dispersion.
 * - Applies premultiplied-alpha safety in gamma adjustment and optional vertical alpha mask.
 */
object Shaders {
    internal const val ROUNDED_RECT_SDF: String = """
float lgRadiusAt(float2 centeredCoord, float4 radii) {
    if (centeredCoord.x >= 0.0) {
        return (centeredCoord.y <= 0.0) ? radii.y : radii.z;
    } else {
        return (centeredCoord.y <= 0.0) ? radii.x : radii.w;
    }
}

float2 lgSafeNormalize(float2 v) {
    float lenSq = dot(v, v);
    if (lenSq <= 1e-8) {
        return float2(0.0, 0.0);
    }
    return v * inversesqrt(lenSq);
}

float lgSdRoundedRect(float2 centeredCoord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(centeredCoord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 lgGradFromCorner(float2 cornerCoord, float2 centeredCoord) {
    float2 sgn = float2(centeredCoord.x < 0.0 ? -1.0 : 1.0, centeredCoord.y < 0.0 ? -1.0 : 1.0);
    if (cornerCoord.x > 0.0 || cornerCoord.y > 0.0) {
        return sgn * lgSafeNormalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sgn * float2(gradX, 1.0 - gradX);
    }
}

float2 lgGradSdRoundedRect(float2 centeredCoord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(centeredCoord) - (halfSize - float2(radius));
    return lgGradFromCorner(cornerCoord, centeredCoord);
}

float lgCircleMap(float x) {
    float clamped = clamp(x, 0.0, 1.0);
    return 1.0 - sqrt(max(1.0 - clamped * clamped, 0.0));
}
"""

    const val REFRACTION_SHADER: String = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float invRefractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float bevelFactor;
""" + ROUNDED_RECT_SDF + """
half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(0.5));
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = lgRadiusAt(centeredCoord, cornerRadii);

    float2 cornerCoord = abs(centeredCoord) - (halfSize - float2(radius));
    float sd = (length(max(cornerCoord, 0.0)) - radius) + min(max(cornerCoord.x, cornerCoord.y), 0.0);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float edgeFactor = clamp(1.0 + sd * invRefractionHeight, 0.0, 1.0);
    float d = lgCircleMap(edgeFactor) * refractionAmount;
    float gradRadius = clamp(radius * bevelFactor, 0.0, min(halfSize.x, halfSize.y));
    float2 edgeGrad = (abs(gradRadius - radius) < 1e-4)
        ? lgGradFromCorner(cornerCoord, centeredCoord)
        : lgGradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 grad = edgeGrad;
    if (depthEffect > 0.0) {
        float2 centerGrad = lgSafeNormalize(centeredCoord);
        grad = lgSafeNormalize(edgeGrad + depthEffect * centerGrad);
    }

    return content.eval(coord + d * grad);
}
"""

    const val REFRACTION_DISPERSION_SHADER: String = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float invRefractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float bevelFactor;
uniform float chromaticAberration;
""" + ROUNDED_RECT_SDF + """
half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(0.5));
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = lgRadiusAt(centeredCoord, cornerRadii);

    float2 cornerCoord = abs(centeredCoord) - (halfSize - float2(radius));
    float sd = (length(max(cornerCoord, 0.0)) - radius) + min(max(cornerCoord.x, cornerCoord.y), 0.0);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float edgeFactor = clamp(1.0 + sd * invRefractionHeight, 0.0, 1.0);
    float d = lgCircleMap(edgeFactor) * refractionAmount;
    float gradRadius = clamp(radius * bevelFactor, 0.0, min(halfSize.x, halfSize.y));
    float2 edgeGrad = (abs(gradRadius - radius) < 1e-4)
        ? lgGradFromCorner(cornerCoord, centeredCoord)
        : lgGradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 grad = edgeGrad;
    if (depthEffect > 0.0) {
        float2 centerGrad = lgSafeNormalize(centeredCoord);
        grad = lgSafeNormalize(edgeGrad + depthEffect * centerGrad);
    }

    float2 refractedCoord = coord + d * grad;
    float2 shift = grad * (d * 0.12 * chromaticAberration * edgeFactor);

    // 3-tap radial dispersion, premultiplied-alpha safe.
    half4 cR = content.eval(refractedCoord + shift);
    half4 cG = content.eval(refractedCoord);
    half4 cB = content.eval(refractedCoord - shift);

    if (cR.a >= half(0.999) && cG.a >= half(0.999) && cB.a >= half(0.999)) {
        return half4(cR.r, cG.g, cB.b, half(1.0));
    }
    float a = clamp((float(cR.a) + float(cG.a) + float(cB.a)) * (1.0 / 3.0), 0.0, 1.0);
    float r = (cR.a > half(1e-3)) ? clamp(float(cR.r) / float(cR.a), 0.0, 1.0) : 0.0;
    float g = (cG.a > half(1e-3)) ? clamp(float(cG.g) / float(cG.a), 0.0, 1.0) : 0.0;
    float b = (cB.a > half(1e-3)) ? clamp(float(cB.b) / float(cB.a), 0.0, 1.0) : 0.0;
    return half4(half(r * a), half(g * a), half(b * a), half(a));
}
"""

    const val DEFAULT_HIGHLIGHT_SHADER: String = """
uniform float2 size;
uniform float4 cornerRadii;
layout(color) uniform half4 color;
uniform float2 lightDir;
uniform float falloff;
uniform float bevelFactor;
""" + ROUNDED_RECT_SDF + """
half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(0.5));
    float2 centeredCoord = coord - halfSize;
    float radius = lgRadiusAt(centeredCoord, cornerRadii);

    float gradRadius = clamp(radius * bevelFactor, 0.0, min(halfSize.x, halfSize.y));
    float2 grad = lgGradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float d = abs(dot(grad, lightDir));
    half intensity;
    if (falloff <= 0.0) {
        intensity = half(1.0);
    } else if (d <= 0.0) {
        intensity = half(0.0);
    } else if (abs(falloff - 1.0) < 1e-4) {
        intensity = half(d);
    } else {
        intensity = half(pow(max(d, 1e-6), falloff));
    }
    return color * intensity;
}
"""

    const val AMBIENT_HIGHLIGHT_SHADER: String = """
uniform float2 size;
uniform float4 cornerRadii;
uniform float2 lightDir;
uniform float falloff;
uniform float bevelFactor;
""" + ROUNDED_RECT_SDF + """
half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(0.5));
    float2 centeredCoord = coord - halfSize;
    float radius = lgRadiusAt(centeredCoord, cornerRadii);

    float gradRadius = clamp(radius * bevelFactor, 0.0, min(halfSize.x, halfSize.y));
    float2 grad = lgGradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float d = dot(grad, lightDir);
    float ad = abs(d);
    half intensity;
    if (falloff <= 0.0) {
        intensity = half(1.0);
    } else if (ad <= 0.0) {
        intensity = half(0.0);
    } else if (abs(falloff - 1.0) < 1e-4) {
        intensity = half(ad);
    } else {
        intensity = half(pow(max(ad, 1e-6), falloff));
    }
    half t = half(step(0.0, d));
    return half4(t, t, t, half(1.0)) * intensity;
}
"""

    const val GAMMA_ADJUSTMENT_SHADER: String = """
uniform shader content;
uniform float power;

half4 main(float2 coord) {
    half4 c = content.eval(coord);
    if (c.a <= half(1e-4)) {
        return half4(0.0);
    }
    float alpha = float(c.a);
    float3 rgb = max(float3(c.rgb) / alpha, float3(0.0));
    float3 safeRgb = max(rgb, float3(1e-6));
    float3 adjusted = pow(safeRgb, float3(max(power, 0.001))) * step(float3(1e-6), rgb);
    return half4(half3(adjusted * alpha), c.a);
}
"""

    const val VERTICAL_ALPHA_MASK_SHADER: String = """
uniform shader content;
uniform float offsetY;
uniform float invHeight;
uniform float4 stops;
uniform float4 invSpans;
uniform float4 alphas;
uniform float endAlpha;

half4 main(float2 coord) {
    float t = clamp((coord.y + offsetY) * invHeight, 0.0, 1.0);
    float a;
    if (t <= stops.y) {
        a = mix(alphas.x, alphas.y, clamp((t - stops.x) * invSpans.x, 0.0, 1.0));
    } else if (t <= stops.z) {
        a = mix(alphas.y, alphas.z, clamp((t - stops.y) * invSpans.y, 0.0, 1.0));
    } else if (t <= stops.w) {
        a = mix(alphas.z, alphas.w, clamp((t - stops.z) * invSpans.z, 0.0, 1.0));
    } else {
        a = mix(alphas.w, endAlpha, clamp((t - stops.w) * invSpans.w, 0.0, 1.0));
    }
    a = clamp(a, 0.0, 1.0);
    if (a <= 0.0) {
        return half4(0.0);
    }
    return content.eval(coord) * half(a);
}
"""
}
