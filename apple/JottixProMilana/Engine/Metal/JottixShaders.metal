#include <metal_stdlib>
using namespace metal;

// ============================================================================
// Shared Uniform & Instance Structs (16-byte / standard aligned, no float3!)
// ============================================================================

struct StampInstanceData {
    float4 geom;        // (centerX, centerY, radiusPx, angleRad)
    float4 attr;        // (alpha, aspectRatio, seed, unused)
    float2 smudgeDelta; // (dx, dy) in canvas px
    float2 pad;
};

struct BrushStampUniforms {
    float4 colorAndTip; // rgb = uColor, w = float(tipType)
    float2 canvasSize;
    float hardness;
    float grainStrength;
    float grainScale;
    float pad0;
    float2 pad1;
};

struct SmudgeStampUniforms {
    float2 canvasSize;
    float hardness;
    float grainStrength;
    float grainScale;
    float smudgeStrength;
    int32_t tipType;
    int32_t alphaLock;
    int32_t hasSelectionMask;
    int32_t pad0;
};

struct StrokeBakeUniforms {
    float strokeOpacity;
    int32_t isEraser;
    int32_t alphaLock;
    int32_t hasSelectionMask;
};

struct LayerCompositeUniforms {
    float layerOpacity;
    int32_t blendMode;
    int32_t hasActiveStroke;
    int32_t strokeOnMask;
    float strokeOpacity;
    int32_t strokeIsEraser;
    int32_t alphaLock;
    int32_t hasLayerMask;
    int32_t hasClippingMask;
    float clipBaseAlphaScale;
    int32_t hasClipBaseMask;
    int32_t hasSelectionMask;
};

struct CanvasDisplayUniforms {
    float4x4 mvpMatrix;
    float2 canvasSize;
    float checkerSizePx;
    float pad0;
};

struct FilterHsbCurvesUniforms {
    float hueShift;
    float saturation;
    float brightness;
    int32_t hasCurve;
    int32_t hasSelectionMask;
    int32_t pad0;
    float2 pad1;
};

struct FilterBlurUniforms {
    float2 texelSize;
    float2 direction;
    float radius;
    int32_t hasSelectionMask;
    float2 pad0;
};

struct FilterSharpenUniforms {
    float2 texelSize;
    float strength;
    int32_t hasSelectionMask;
};

struct LiquifyUniforms {
    float2 canvasSize;
    float2 center;
    float2 delta;
    float radius;
    float strength;
    int32_t mode;
    int32_t hasSelectionMask;
    float2 pad0;
};

struct TransformQuadUniforms {
    float2 canvasSize;
    float2 cornerTL;
    float2 cornerTR;
    float2 cornerBR;
    float2 cornerBL;
    float2 pad0;
    float4 srcUvRect; // (uMin, vMin, uMax, vMax) top-down
};

struct MaskExtractUniforms {
    int32_t invertMask;
    int32_t pad0;
    float2 pad1;
};

// ============================================================================
// Noise Helpers
// ============================================================================

static inline float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

static inline float valueNoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

static inline float computeTipMask(
    float2 localPos,
    float2 canvasPos,
    float seed,
    float hardness,
    float grainStrength,
    float grainScale,
    int32_t tipType
) {
    float dist = length(localPos);
    float mask = 0.0;
    float gScale = grainScale > 0.001 ? grainScale : 1.0;
    float2 grainCoord = canvasPos / gScale;

    if (tipType == 2) {
        // Flat calligraphy chisel: rounded super-ellipse
        float2 p = abs(localPos);
        float2 p2 = p * p;
        float d = sqrt(sqrt(p2.x * p2.x + p2.y * p2.y));
        float inner = clamp(hardness, 0.0, 0.96);
        mask = 1.0 - smoothstep(inner, 1.0, d);
    } else if (tipType == 3) {
        // Soft Airbrush
        if (dist >= 1.0) return 0.0;
        float g = 1.0 - dist;
        mask = g * g * (3.0 - 2.0 * g);
        mask = mix(mask * mask, 1.0 - smoothstep(hardness * 0.85, 1.0, dist), hardness);
    } else if (tipType == 4) {
        // Bristle Oil
        if (dist >= 1.0) return 0.0;
        float edge = 1.0 - smoothstep(clamp(hardness, 0.0, 0.94), 1.0, dist);
        float bristles = valueNoise(float2(localPos.x * (16.0 / gScale) + seed * 5.0, localPos.y * 4.0));
        float fine = valueNoise(grainCoord * 0.28);
        mask = edge * mix(1.0, smoothstep(0.22, 0.78, bristles * 0.7 + fine * 0.3), max(grainStrength, 0.45));
    } else {
        // Round (0) & Pencil Grain (1)
        if (dist >= 1.0) return 0.0;
        float inner = clamp(hardness, 0.0, 0.96);
        mask = 1.0 - smoothstep(inner, 1.0, dist);
        if (tipType == 1 || grainStrength > 0.01) {
            float tooth = valueNoise(grainCoord * 0.35);
            float fine = valueNoise(grainCoord * 0.95 + float2(17.3, 9.1));
            float grain = smoothstep(0.18, 0.85, tooth * 0.65 + fine * 0.35);
            mask *= mix(1.0, grain, grainStrength);
        }
    }
    return mask;
}

// ============================================================================
// 1. Brush Stamp Shader
// ============================================================================

struct BrushStampOut {
    float4 position [[position]];
    float2 localPos;
    float2 canvasPos;
    float alpha;
    float seed;
};

constant float2 kUnitQuad[4] = {
    float2(-1.0, -1.0),
    float2( 1.0, -1.0),
    float2(-1.0,  1.0),
    float2( 1.0,  1.0)
};

vertex BrushStampOut brushStampVertex(
    uint vertexId [[vertex_id]],
    uint instanceId [[instance_id]],
    constant StampInstanceData* instances [[buffer(0)]],
    constant BrushStampUniforms& u [[buffer(1)]]
) {
    StampInstanceData inst = instances[instanceId];
    float2 unitPos = kUnitQuad[vertexId];
    float2 center = inst.geom.xy;
    float radius = inst.geom.z;
    float angle = inst.geom.w;
    float aspect = inst.attr.y;

    float paddedRadius = radius + 1.5;
    float2 scaled = float2(unitPos.x * paddedRadius, unitPos.y * paddedRadius * aspect);
    float c = cos(angle);
    float s = sin(angle);
    float2 rotated = float2(scaled.x * c - scaled.y * s, scaled.x * s + scaled.y * c);
    float2 canvasPos = center + rotated;

    float2 ndc = float2(
        (canvasPos.x / u.canvasSize.x) * 2.0 - 1.0,
        1.0 - (canvasPos.y / u.canvasSize.y) * 2.0
    );

    float padScale = paddedRadius / max(radius, 0.5);

    BrushStampOut out;
    out.position = float4(ndc, 0.0, 1.0);
    out.localPos = unitPos * padScale;
    out.canvasPos = canvasPos;
    out.alpha = inst.attr.x;
    out.seed = inst.attr.z;
    return out;
}

fragment float4 brushStampFragment(
    BrushStampOut in [[stage_in]],
    constant BrushStampUniforms& u [[buffer(1)]]
) {
    int32_t tipType = int32_t(round(u.colorAndTip.w));
    float mask = computeTipMask(
        in.localPos, in.canvasPos, in.seed,
        u.hardness, u.grainStrength, u.grainScale, tipType
    );
    float finalAlpha = clamp(mask * in.alpha, 0.0, 1.0);
    if (finalAlpha < 0.002) discard_fragment();
    return float4(u.colorAndTip.rgb * finalAlpha, finalAlpha);
}

// ============================================================================
// 2. Smudge Stamp Shader
// ============================================================================

struct SmudgeStampOut {
    float4 position [[position]];
    float2 localPos;
    float2 canvasPos;
    float2 smudgeDelta;
    float alpha;
    float seed;
};

vertex SmudgeStampOut smudgeStampVertex(
    uint vertexId [[vertex_id]],
    uint instanceId [[instance_id]],
    constant StampInstanceData* instances [[buffer(0)]],
    constant SmudgeStampUniforms& u [[buffer(1)]]
) {
    StampInstanceData inst = instances[instanceId];
    float2 unitPos = kUnitQuad[vertexId];
    float2 center = inst.geom.xy;
    float radius = inst.geom.z;
    float angle = inst.geom.w;
    float aspect = inst.attr.y;

    float paddedRadius = radius + 1.5;
    float2 scaled = float2(unitPos.x * paddedRadius, unitPos.y * paddedRadius * aspect);
    float c = cos(angle);
    float s = sin(angle);
    float2 rotated = float2(scaled.x * c - scaled.y * s, scaled.x * s + scaled.y * c);
    float2 canvasPos = center + rotated;

    float2 ndc = float2(
        (canvasPos.x / u.canvasSize.x) * 2.0 - 1.0,
        1.0 - (canvasPos.y / u.canvasSize.y) * 2.0
    );

    float padScale = paddedRadius / max(radius, 0.5);

    SmudgeStampOut out;
    out.position = float4(ndc, 0.0, 1.0);
    out.localPos = unitPos * padScale;
    out.canvasPos = canvasPos;
    out.smudgeDelta = inst.smudgeDelta;
    out.alpha = inst.attr.x;
    out.seed = inst.attr.z;
    return out;
}

fragment float4 smudgeStampFragment(
    SmudgeStampOut in [[stage_in]],
    constant SmudgeStampUniforms& u [[buffer(1)]],
    texture2d<float> sourceTex [[texture(0)]],
    texture2d<float> selectionMaskTex [[texture(1)]]
) {
    constexpr sampler texSampler(mag_filter::linear, min_filter::linear, address::clamp_to_edge);

    float mask = computeTipMask(
        in.localPos, in.canvasPos, in.seed,
        u.hardness, u.grainStrength, u.grainScale, u.tipType
    );

    float2 curUv = clamp(in.canvasPos / u.canvasSize, float2(0.0), float2(1.0));
    float weight = clamp(mask * in.alpha * u.smudgeStrength, 0.0, 0.98);
    if (u.hasSelectionMask == 1) {
        weight *= selectionMaskTex.sample(texSampler, curUv).r;
    }
    if (weight < 0.002) discard_fragment();

    float2 pulledPos = in.canvasPos - in.smudgeDelta;
    float2 pulledUv = clamp(pulledPos / u.canvasSize, float2(0.0), float2(1.0));

    float4 dst = sourceTex.sample(texSampler, curUv);
    float4 pulled = sourceTex.sample(texSampler, pulledUv);

    if (u.alphaLock == 1) {
        if (dst.a < 0.0001) {
            return float4(0.0);
        }
        float3 dstRgb = dst.rgb / dst.a;
        float3 pulledRgb = pulled.a > 0.0001 ? (pulled.rgb / pulled.a) : dstRgb;
        float rgbWeight = weight * (pulled.a > 0.0001 ? pulled.a : 0.0);
        float3 mixedRgb = mix(dstRgb, pulledRgb, rgbWeight);
        return float4(mixedRgb * dst.a, dst.a);
    }
    return mix(dst, pulled, weight);
}

// ============================================================================
// 3. Fullscreen Pass-Through Vertex Shader (top-down Metal UV convention)
// ============================================================================

struct FullscreenOut {
    float4 position [[position]];
    float2 uv;
};

vertex FullscreenOut fullscreenVertex(uint vertexId [[vertex_id]]) {
    // Triangle strip: TL, TR, BL, BR
    constant float2 positions[4] = {
        float2(-1.0,  1.0),
        float2( 1.0,  1.0),
        float2(-1.0, -1.0),
        float2( 1.0, -1.0)
    };
    constant float2 uvs[4] = {
        float2(0.0, 0.0),
        float2(1.0, 0.0),
        float2(0.0, 1.0),
        float2(1.0, 1.0)
    };
    FullscreenOut out;
    out.position = float4(positions[vertexId], 0.0, 1.0);
    out.uv = uvs[vertexId];
    return out;
}

// ============================================================================
// 4. Stroke Bake Fragment Shader
// ============================================================================

fragment float4 strokeBakeFragment(
    FullscreenOut in [[stage_in]],
    constant StrokeBakeUniforms& u [[buffer(0)]],
    texture2d<float> baseLayer [[texture(0)]],
    texture2d<float> strokeLayer [[texture(1)]],
    texture2d<float> selectionMaskTex [[texture(2)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float4 dst = baseLayer.sample(s, in.uv);
    float4 src = strokeLayer.sample(s, in.uv) * u.strokeOpacity;
    if (u.hasSelectionMask == 1) {
        src *= selectionMaskTex.sample(s, in.uv).r;
    }

    if (u.isEraser == 1) {
        float keep = clamp(1.0 - src.a, 0.0, 1.0);
        return dst * keep;
    }

    if (u.alphaLock == 1) {
        if (dst.a < 0.0001) {
            return float4(0.0);
        }
        float3 dstRgb = dst.rgb / dst.a;
        float3 srcRgb = src.a > 0.0001 ? (src.rgb / src.a) : float3(0.0);
        float3 blended = mix(dstRgb, srcRgb, src.a);
        return float4(blended * dst.a, dst.a);
    }

    return src + dst * (1.0 - src.a);
}

// ============================================================================
// 5. Layer Composite Fragment Shader (16 Pro Blend Modes)
// ============================================================================

static inline float lum(float3 c) {
    return dot(c, float3(0.299, 0.587, 0.114));
}

static inline float3 clipColor(float3 c) {
    float l = lum(c);
    float n = min(min(c.r, c.g), c.b);
    float x = max(max(c.r, c.g), c.b);
    if (n < 0.0) {
        c = l + (((c - l) * l) / max(l - n, 0.0001));
    }
    if (x > 1.0) {
        c = l + (((c - l) * (1.0 - l)) / max(x - l, 0.0001));
    }
    return c;
}

static inline float3 setLum(float3 c, float l) {
    float d = l - lum(c);
    return clipColor(c + float3(d));
}

static inline float sat(float3 c) {
    return max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b);
}

static inline float3 setSat(float3 c, float s) {
    float minC = min(min(c.r, c.g), c.b);
    float maxC = max(max(c.r, c.g), c.b);
    float span = maxC - minC;
    if (span <= 0.0001) return float3(0.0);
    return ((c - float3(minC)) / span) * s;
}

static inline float3 blendChannelSoftLight(float3 b, float3 s) {
    float3 d = mix(
        sqrt(max(b, float3(0.0))),
        ((16.0 * b - 12.0) * b + 4.0) * b,
        step(b, float3(0.25))
    );
    float3 low = b - (1.0 - 2.0 * s) * b * (1.0 - b);
    float3 high = b + (2.0 * s - 1.0) * (d - b);
    return mix(high, low, step(s, float3(0.5)));
}

static inline float3 applyBlend(float3 b, float3 s, int32_t mode) {
    if (mode == 0) return s;
    if (mode == 1) return b * s;
    if (mode == 2) return 1.0 - (1.0 - b) * (1.0 - s);
    if (mode == 3) return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(float3(0.5), b));
    if (mode == 4) return blendChannelSoftLight(b, s);
    if (mode == 5) return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(float3(0.5), s));
    if (mode == 6) return min(b + s, float3(1.0));
    if (mode == 7) {
        return float3(
            s.r >= 0.999 ? 1.0 : min(1.0, b.r / max(1.0 - s.r, 0.0001)),
            s.g >= 0.999 ? 1.0 : min(1.0, b.g / max(1.0 - s.g, 0.0001)),
            s.b >= 0.999 ? 1.0 : min(1.0, b.b / max(1.0 - s.b, 0.0001))
        );
    }
    if (mode == 8) {
        return float3(
            s.r <= 0.001 ? 0.0 : 1.0 - min(1.0, (1.0 - b.r) / max(s.r, 0.0001)),
            s.g <= 0.001 ? 0.0 : 1.0 - min(1.0, (1.0 - b.g) / max(s.g, 0.0001)),
            s.b <= 0.001 ? 0.0 : 1.0 - min(1.0, (1.0 - b.b) / max(s.b, 0.0001))
        );
    }
    if (mode == 9) return min(b, s);
    if (mode == 10) return max(b, s);
    if (mode == 11) return abs(b - s);
    if (mode == 12) return setLum(setSat(s, sat(b)), lum(b));
    if (mode == 13) return setLum(setSat(b, sat(s)), lum(b));
    if (mode == 14) return setLum(s, lum(b));
    if (mode == 15) return setLum(b, lum(s));
    return s;
}

fragment float4 layerCompositeFragment(
    FullscreenOut in [[stage_in]],
    constant LayerCompositeUniforms& u [[buffer(0)]],
    texture2d<float> backdropTex [[texture(0)]],
    texture2d<float> layerTex [[texture(1)]],
    texture2d<float> activeStrokeTex [[texture(2)]],
    texture2d<float> layerMaskTex [[texture(3)]],
    texture2d<float> clipBaseTex [[texture(4)]],
    texture2d<float> clipBaseMaskTex [[texture(5)]],
    texture2d<float> selectionMaskTex [[texture(6)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float4 dst = backdropTex.sample(s, in.uv);
    float4 src = layerTex.sample(s, in.uv);

    if (u.hasActiveStroke == 1 && u.strokeOnMask == 0) {
        float4 st = activeStrokeTex.sample(s, in.uv) * u.strokeOpacity;
        if (u.hasSelectionMask == 1) {
            st *= selectionMaskTex.sample(s, in.uv).r;
        }
        if (u.strokeIsEraser == 1) {
            src = src * clamp(1.0 - st.a, 0.0, 1.0);
        } else if (u.alphaLock == 1) {
            if (src.a > 0.0001) {
                float3 sRgb = src.rgb / src.a;
                float3 stRgb = st.a > 0.0001 ? (st.rgb / st.a) : float3(0.0);
                src = float4(mix(sRgb, stRgb, st.a) * src.a, src.a);
            }
        } else {
            src = st + src * (1.0 - st.a);
        }
    }

    if (u.hasLayerMask == 1) {
        float4 maskSample = layerMaskTex.sample(s, in.uv);
        if (u.hasActiveStroke == 1 && u.strokeOnMask == 1) {
            float4 st = activeStrokeTex.sample(s, in.uv) * u.strokeOpacity;
            if (u.hasSelectionMask == 1) {
                st *= selectionMaskTex.sample(s, in.uv).r;
            }
            if (u.strokeIsEraser == 1) {
                maskSample = maskSample * clamp(1.0 - st.a, 0.0, 1.0);
            } else {
                maskSample = st + maskSample * (1.0 - st.a);
            }
        }
        float maskFactor = clamp(lum(maskSample.rgb), 0.0, 1.0);
        src *= maskFactor;
    }

    src *= u.layerOpacity;

    if (u.hasClippingMask == 1) {
        float clipScale = u.clipBaseAlphaScale > 0.0 ? u.clipBaseAlphaScale : 1.0;
        float clipAlpha = clipBaseTex.sample(s, in.uv).a * clipScale;
        if (u.hasClipBaseMask == 1) {
            clipAlpha *= clamp(lum(clipBaseMaskTex.sample(s, in.uv).rgb), 0.0, 1.0);
        }
        src *= clamp(clipAlpha, 0.0, 1.0);
    }

    if (src.a <= 0.0001) {
        return dst;
    }

    if (u.blendMode == 0 || dst.a <= 0.0001) {
        return src + dst * (1.0 - src.a);
    }

    float3 bRgb = dst.rgb / dst.a;
    float3 sRgb = src.rgb / src.a;
    float3 blended = clamp(applyBlend(bRgb, sRgb, u.blendMode), 0.0, 1.0);

    float outA = src.a + dst.a * (1.0 - src.a);
    float3 outRgb = (1.0 - dst.a) * src.rgb
                  + (1.0 - src.a) * dst.rgb
                  + src.a * dst.a * blended;
    return float4(outRgb, outA);
}

// ============================================================================
// 6. Canvas Display Shader
// ============================================================================

struct CanvasDisplayOut {
    float4 position [[position]];
    float2 uv;
    float2 canvasPos;
};

vertex CanvasDisplayOut canvasDisplayVertex(
    uint vertexId [[vertex_id]],
    constant CanvasDisplayUniforms& u [[buffer(0)]]
) {
    constant float2 uvs[4] = {
        float2(0.0, 0.0),
        float2(1.0, 0.0),
        float2(0.0, 1.0),
        float2(1.0, 1.0)
    };
    float2 uv = uvs[vertexId];
    float2 canvasPos = uv * u.canvasSize;
    CanvasDisplayOut out;
    out.position = u.mvpMatrix * float4(canvasPos, 0.0, 1.0);
    out.uv = uv;
    out.canvasPos = canvasPos;
    return out;
}

fragment float4 canvasDisplayFragment(
    CanvasDisplayOut in [[stage_in]],
    constant CanvasDisplayUniforms& u [[buffer(0)]],
    texture2d<float> compositeTex [[texture(0)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::nearest, address::clamp_to_edge);
    float4 tex = compositeTex.sample(s, in.uv);
    float2 cell = floor(in.canvasPos / max(u.checkerSizePx, 8.0));
    float parity = fmod(cell.x + cell.y, 2.0);
    float3 checker = mix(float3(0.78), float3(0.92), parity);
    float3 finalRgb = tex.rgb + checker * (1.0 - tex.a);
    return float4(finalRgb, 1.0);
}

// ============================================================================
// 7. HSB + Tone Curve LUT Filter
// ============================================================================

static inline float3 rgbToHsv(float3 c) {
    float4 K = float4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    float4 p = mix(float4(c.bg, K.wz), float4(c.gb, K.xy), step(c.b, c.g));
    float4 q = mix(float4(p.xyw, c.r), float4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return float3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

static inline float3 hsvToRgb(float3 c) {
    float4 K = float4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    float3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

fragment float4 filterHsbCurvesFragment(
    FullscreenOut in [[stage_in]],
    constant FilterHsbCurvesUniforms& u [[buffer(0)]],
    texture2d<float> sourceTex [[texture(0)]],
    texture2d<float> curveLutTex [[texture(1)]],
    texture2d<float> selectionMaskTex [[texture(2)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float4 src = sourceTex.sample(s, in.uv);
    if (src.a <= 0.0001) return float4(0.0);

    float sel = u.hasSelectionMask == 1 ? selectionMaskTex.sample(s, in.uv).r : 1.0;
    if (sel <= 0.001) return src;

    float3 rgb = clamp(src.rgb / src.a, 0.0, 1.0);
    float3 hsv = rgbToHsv(rgb);
    hsv.x = fract(hsv.x + u.hueShift / 360.0);
    hsv.y = clamp(hsv.y * max(1.0 + u.saturation / 100.0, 0.0), 0.0, 1.0);
    float bri = u.brightness / 100.0;
    if (bri >= 0.0) {
        hsv.z = clamp(hsv.z + bri * (1.0 - hsv.z * 0.25), 0.0, 1.0);
    } else {
        hsv.z = clamp(hsv.z * (1.0 + bri), 0.0, 1.0);
    }
    float3 adj = hsvToRgb(hsv);

    if (u.hasCurve == 1) {
        adj.r = curveLutTex.sample(s, float2(clamp(adj.r, 0.0, 1.0), 0.5)).r;
        adj.g = curveLutTex.sample(s, float2(clamp(adj.g, 0.0, 1.0), 0.5)).r;
        adj.b = curveLutTex.sample(s, float2(clamp(adj.b, 0.0, 1.0), 0.5)).r;
    }

    float3 finalRgb = mix(rgb, clamp(adj, 0.0, 1.0), sel);
    return float4(finalRgb * src.a, src.a);
}

// ============================================================================
// 8. Separable Gaussian Blur & Sharpen Filters
// ============================================================================

fragment float4 filterBlurFragment(
    FullscreenOut in [[stage_in]],
    constant FilterBlurUniforms& u [[buffer(0)]],
    texture2d<float> sourceTex [[texture(0)]],
    texture2d<float> selectionMaskTex [[texture(1)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float4 orig = sourceTex.sample(s, in.uv);
    if (u.radius <= 0.05) return orig;

    float sel = u.hasSelectionMask == 1 ? selectionMaskTex.sample(s, in.uv).r : 1.0;
    if (sel <= 0.001) return orig;

    int halfTaps = clamp(int(ceil(u.radius)), 1, 24);
    float stepPx = u.radius / float(halfTaps);
    float sigma = max(u.radius * 0.45, 0.5);
    float invTwoSigma2 = 1.0 / (2.0 * sigma * sigma);

    float4 acc = orig;
    float weightSum = 1.0;

    for (int i = 1; i <= 24; i++) {
        if (i > halfTaps) break;
        float distPx = float(i) * stepPx;
        float w = exp(-(distPx * distPx) * invTwoSigma2);
        float2 offset = u.direction * u.texelSize * distPx;
        acc += sourceTex.sample(s, clamp(in.uv + offset, float2(0.0), float2(1.0))) * w;
        acc += sourceTex.sample(s, clamp(in.uv - offset, float2(0.0), float2(1.0))) * w;
        weightSum += 2.0 * w;
    }

    float4 blurred = acc / weightSum;
    return mix(orig, blurred, sel);
}

fragment float4 filterSharpenFragment(
    FullscreenOut in [[stage_in]],
    constant FilterSharpenUniforms& u [[buffer(0)]],
    texture2d<float> sourceTex [[texture(0)]],
    texture2d<float> selectionMaskTex [[texture(1)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float4 center = sourceTex.sample(s, in.uv);
    if (u.strength <= 0.001 || center.a <= 0.0001) return center;

    float sel = u.hasSelectionMask == 1 ? selectionMaskTex.sample(s, in.uv).r : 1.0;
    if (sel <= 0.001) return center;

    float2 dx = float2(u.texelSize.x, 0.0);
    float2 dy = float2(0.0, u.texelSize.y);

    float4 blur = center * 4.0
        + sourceTex.sample(s, clamp(in.uv + dx, float2(0.0), float2(1.0))) * 2.0
        + sourceTex.sample(s, clamp(in.uv - dx, float2(0.0), float2(1.0))) * 2.0
        + sourceTex.sample(s, clamp(in.uv + dy, float2(0.0), float2(1.0))) * 2.0
        + sourceTex.sample(s, clamp(in.uv - dy, float2(0.0), float2(1.0))) * 2.0
        + sourceTex.sample(s, clamp(in.uv + dx + dy, float2(0.0), float2(1.0)))
        + sourceTex.sample(s, clamp(in.uv - dx + dy, float2(0.0), float2(1.0)))
        + sourceTex.sample(s, clamp(in.uv + dx - dy, float2(0.0), float2(1.0)))
        + sourceTex.sample(s, clamp(in.uv - dx - dy, float2(0.0), float2(1.0)));
    blur /= 16.0;

    float4 diff = center - blur;
    float outA = clamp(center.a + diff.a * u.strength * 0.5, 0.0, 1.0);
    float3 outRgb = clamp(center.rgb + diff.rgb * u.strength * 2.2, float3(0.0), float3(outA));
    return mix(center, float4(outRgb, outA), sel);
}

// ============================================================================
// 9. GPU Liquify Warp Shader
// ============================================================================

fragment float4 liquifyDisplaceFragment(
    FullscreenOut in [[stage_in]],
    constant LiquifyUniforms& u [[buffer(0)]],
    texture2d<float> sourceTex [[texture(0)]],
    texture2d<float> selectionMaskTex [[texture(1)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float2 p = in.uv * u.canvasSize;
    float2 d = p - u.center;
    float dist = length(d);

    if (dist >= u.radius || u.radius < 1.0) {
        return sourceTex.sample(s, in.uv);
    }

    float t = 1.0 - (dist / u.radius);
    float falloff = t * t * (3.0 - 2.0 * t);
    if (u.hasSelectionMask == 1) {
        falloff *= selectionMaskTex.sample(s, in.uv).r;
    }

    float factor = falloff * clamp(u.strength, 0.0, 1.0);
    float2 srcPos = p;

    if (u.mode == 0) {
        srcPos = p - u.delta * factor;
    } else if (u.mode == 1 || u.mode == 2) {
        float signDir = (u.mode == 1) ? -1.0 : 1.0;
        float angle = signDir * factor * 0.45;
        float c = cos(angle);
        float sn = sin(angle);
        srcPos = u.center + float2(d.x * c - d.y * sn, d.x * sn + d.y * c);
    } else if (u.mode == 3) {
        srcPos = u.center + d * (1.0 + factor * 0.35);
    } else if (u.mode == 4) {
        srcPos = u.center + d * (1.0 - factor * 0.35);
    }

    float2 srcUv = clamp(srcPos / u.canvasSize, float2(0.0), float2(1.0));
    return sourceTex.sample(s, srcUv);
}

// ============================================================================
// 10. Bilinear Subdivided Free Transform & Selection Mask Extract
// ============================================================================

struct TransformQuadOut {
    float4 position [[position]];
    float2 uv;
};

vertex TransformQuadOut transformQuadVertex(
    uint vertexId [[vertex_id]],
    constant float2* gridUvs [[buffer(0)]],
    constant TransformQuadUniforms& u [[buffer(1)]]
) {
    float2 gridUv = gridUvs[vertexId];
    float2 topEdge = mix(u.cornerTL, u.cornerTR, gridUv.x);
    float2 botEdge = mix(u.cornerBL, u.cornerBR, gridUv.x);
    float2 canvasPos = mix(topEdge, botEdge, gridUv.y);

    float2 ndc = float2(
        (canvasPos.x / u.canvasSize.x) * 2.0 - 1.0,
        1.0 - (canvasPos.y / u.canvasSize.y) * 2.0
    );

    TransformQuadOut out;
    out.position = float4(ndc, 0.0, 1.0);
    out.uv = float2(
        mix(u.srcUvRect.x, u.srcUvRect.z, gridUv.x),
        mix(u.srcUvRect.y, u.srcUvRect.w, gridUv.y)
    );
    return out;
}

fragment float4 transformQuadFragment(
    TransformQuadOut in [[stage_in]],
    texture2d<float> sourceTex [[texture(0)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    return sourceTex.sample(s, in.uv);
}

fragment float4 maskExtractFragment(
    FullscreenOut in [[stage_in]],
    constant MaskExtractUniforms& u [[buffer(0)]],
    texture2d<float> sourceTex [[texture(0)]],
    texture2d<float> maskTex [[texture(1)]]
) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float4 src = sourceTex.sample(s, in.uv);
    float m = maskTex.sample(s, in.uv).r;
    float factor = (u.invertMask == 1) ? (1.0 - m) : m;
    return src * factor;
}
