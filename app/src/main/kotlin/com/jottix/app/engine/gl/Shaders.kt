package com.jottix.app.engine.gl

/**
 * OpenGL ES 3.00 shaders for Jottix:
 * 1. BrushStampShader: procedural GPU brush tip (round, soft airbrush, pencil grain, calligraphy chisel, bristle)
 * 2. LayerBlendShader: full 16-mode premultiplied alpha compositing + live stroke/eraser preview + alpha lock
 * 3. CanvasDisplayShader: renders final composited canvas with transparency checkerboard + subtle drop shadow framing
 */
object Shaders {

    /**
     * Instanced / quad stamp shader for rendering brush dabs into the stroke FBO.
     * Vertex attributes:
     *  layout(location = 0) vec2 aUnitPos   -> unit quad corners (-1..1)
     *  layout(location = 1) vec4 aStampGeom -> (centerX, centerY, radiusPx, angleRad)
     *  layout(location = 2) vec4 aStampAttr -> (alpha, aspectRatio, seed, unused)
     */
    const val BRUSH_STAMP_VERT = """#version 300 es
        precision highp float;

        layout(location = 0) in vec2 aUnitPos;
        layout(location = 1) in vec4 aStampGeom;
        layout(location = 2) in vec4 aStampAttr;

        uniform vec2 uCanvasSize;

        out vec2 vLocalPos;
        out vec2 vCanvasPos;
        out float vAlpha;
        out float vAspect;
        out float vSeed;

        void main() {
            vec2 center = aStampGeom.xy;
            float radius = aStampGeom.z;
            float angle = aStampGeom.w;
            float aspect = aStampAttr.y;

            // Pad quad by 1.5px for crisp anti-aliasing at small brush sizes
            float paddedRadius = radius + 1.5;
            vec2 scaled = vec2(aUnitPos.x * paddedRadius, aUnitPos.y * paddedRadius * aspect);
            float c = cos(angle);
            float s = sin(angle);
            vec2 rotated = vec2(
                scaled.x * c - scaled.y * s,
                scaled.x * s + scaled.y * c
            );
            vec2 canvasPos = center + rotated;

            vec2 ndc = vec2(
                (canvasPos.x / uCanvasSize.x) * 2.0 - 1.0,
                1.0 - (canvasPos.y / uCanvasSize.y) * 2.0
            );
            gl_Position = vec4(ndc, 0.0, 1.0);

            float padScale = paddedRadius / max(radius, 0.5);
            vLocalPos = aUnitPos * padScale;
            vCanvasPos = canvasPos;
            vAlpha = aStampAttr.x;
            vAspect = aspect;
            vSeed = aStampAttr.z;
        }
    """

    const val BRUSH_STAMP_FRAG = """#version 300 es
        precision highp float;

        in vec2 vLocalPos;
        in vec2 vCanvasPos;
        in float vAlpha;
        in float vAspect;
        in float vSeed;

        uniform vec3 uColor;
        uniform float uHardness;
        uniform float uGrainStrength;
        uniform float uGrainScale;
        uniform int uTipType;

        out vec4 fragColor;

        float hash21(vec2 p) {
            p = fract(p * vec2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float valueNoise(vec2 p) {
            vec2 i = floor(p);
            vec2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + vec2(1.0, 0.0));
            float c = hash21(i + vec2(0.0, 1.0));
            float d = hash21(i + vec2(1.0, 1.0));
            return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
        }

        void main() {
            float dist = length(vLocalPos);
            float mask = 0.0;
            float gScale = uGrainScale > 0.001 ? uGrainScale : 1.0;
            vec2 grainCoord = vCanvasPos / gScale;

            if (uTipType == 2) {
                // Flat calligraphy chisel: rounded super-ellipse
                vec2 p = abs(vLocalPos);
                vec2 p2 = p * p;
                float d = sqrt(sqrt(p2.x * p2.x + p2.y * p2.y));
                float inner = clamp(uHardness, 0.0, 0.96);
                mask = 1.0 - smoothstep(inner, 1.0, d);
            } else if (uTipType == 3) {
                // Soft Airbrush: smooth Gaussian-like radial falloff
                if (dist >= 1.0) discard;
                float g = 1.0 - dist;
                mask = g * g * (3.0 - 2.0 * g);
                mask = mix(mask * mask, 1.0 - smoothstep(uHardness * 0.85, 1.0, dist), uHardness);
            } else if (uTipType == 4) {
                // Bristle Oil: multi-bristle streaks across tip width
                if (dist >= 1.0) discard;
                float edge = 1.0 - smoothstep(clamp(uHardness, 0.0, 0.94), 1.0, dist);
                float bristles = valueNoise(vec2(vLocalPos.x * (16.0 / gScale) + vSeed * 5.0, vLocalPos.y * 4.0));
                float fine = valueNoise(grainCoord * 0.28);
                mask = edge * mix(1.0, smoothstep(0.22, 0.78, bristles * 0.7 + fine * 0.3), max(uGrainStrength, 0.45));
            } else {
                // Round (0) & Pencil Grain (1)
                if (dist >= 1.0) discard;
                float inner = clamp(uHardness, 0.0, 0.96);
                mask = 1.0 - smoothstep(inner, 1.0, dist);
                if (uTipType == 1 || uGrainStrength > 0.01) {
                    // World-anchored paper tooth + fine graphite grain
                    float tooth = valueNoise(grainCoord * 0.35);
                    float fine = valueNoise(grainCoord * 0.95 + vec2(17.3, 9.1));
                    float grain = smoothstep(0.18, 0.85, tooth * 0.65 + fine * 0.35);
                    mask *= mix(1.0, grain, uGrainStrength);
                }
            }

            float finalAlpha = clamp(mask * vAlpha, 0.0, 1.0);
            if (finalAlpha < 0.002) discard;

            // Premultiplied alpha output
            fragColor = vec4(uColor * finalAlpha, finalAlpha);
        }
    """

    /**
     * Instanced / quad stamp shader for GPU Smudge tool.
     * Pulls pixels from the previous layer texture offset by [aSmudgeDelta] (canvas px)
     * and blends them smoothly into the current pixel using the brush tip mask and [uSmudgeStrength].
     *
     * Vertex attributes:
     *  layout(location = 0) vec2 aUnitPos     -> unit quad corners (-1..1)
     *  layout(location = 1) vec4 aStampGeom   -> (centerX, centerY, radiusPx, angleRad)
     *  layout(location = 2) vec4 aStampAttr   -> (alpha, aspectRatio, seed, unused)
     *  layout(location = 3) vec2 aSmudgeDelta -> (dx, dy) drag vector in canvas pixels
     */
    const val SMUDGE_STAMP_VERT = """#version 300 es
        precision highp float;

        layout(location = 0) in vec2 aUnitPos;
        layout(location = 1) in vec4 aStampGeom;
        layout(location = 2) in vec4 aStampAttr;
        layout(location = 3) in vec2 aSmudgeDelta;

        uniform vec2 uCanvasSize;

        out vec2 vLocalPos;
        out vec2 vCanvasPos;
        out vec2 vSmudgeDelta;
        out float vAlpha;
        out float vSeed;

        void main() {
            vec2 center = aStampGeom.xy;
            float radius = aStampGeom.z;
            float angle = aStampGeom.w;
            float aspect = aStampAttr.y;

            float paddedRadius = radius + 1.5;
            vec2 scaled = vec2(aUnitPos.x * paddedRadius, aUnitPos.y * paddedRadius * aspect);
            float c = cos(angle);
            float s = sin(angle);
            vec2 rotated = vec2(
                scaled.x * c - scaled.y * s,
                scaled.x * s + scaled.y * c
            );
            vec2 canvasPos = center + rotated;

            vec2 ndc = vec2(
                (canvasPos.x / uCanvasSize.x) * 2.0 - 1.0,
                1.0 - (canvasPos.y / uCanvasSize.y) * 2.0
            );
            gl_Position = vec4(ndc, 0.0, 1.0);

            float padScale = paddedRadius / max(radius, 0.5);
            vLocalPos = aUnitPos * padScale;
            vCanvasPos = canvasPos;
            vSmudgeDelta = aSmudgeDelta;
            vAlpha = aStampAttr.x;
            vSeed = aStampAttr.z;
        }
    """

    const val SMUDGE_STAMP_FRAG = """#version 300 es
        precision highp float;

        in vec2 vLocalPos;
        in vec2 vCanvasPos;
        in vec2 vSmudgeDelta;
        in float vAlpha;
        in float vSeed;

        uniform sampler2D uSourceTex;
        uniform sampler2D uSelectionMaskTex;
        uniform int uHasSelectionMask;
        uniform vec2 uCanvasSize;
        uniform float uHardness;
        uniform float uGrainStrength;
        uniform float uGrainScale;
        uniform float uSmudgeStrength;
        uniform int uTipType;
        uniform int uAlphaLock;

        out vec4 fragColor;

        float hash21(vec2 p) {
            p = fract(p * vec2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float valueNoise(vec2 p) {
            vec2 i = floor(p);
            vec2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + vec2(1.0, 0.0));
            float c = hash21(i + vec2(0.0, 1.0));
            float d = hash21(i + vec2(1.0, 1.0));
            return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
        }

        void main() {
            float dist = length(vLocalPos);
            float mask = 0.0;
            float gScale = uGrainScale > 0.001 ? uGrainScale : 1.0;
            vec2 grainCoord = vCanvasPos / gScale;

            if (uTipType == 2) {
                vec2 p = abs(vLocalPos);
                vec2 p2 = p * p;
                float d = sqrt(sqrt(p2.x * p2.x + p2.y * p2.y));
                float inner = clamp(uHardness, 0.0, 0.96);
                mask = 1.0 - smoothstep(inner, 1.0, d);
            } else if (uTipType == 3) {
                if (dist >= 1.0) discard;
                float g = 1.0 - dist;
                mask = g * g * (3.0 - 2.0 * g);
                mask = mix(mask * mask, 1.0 - smoothstep(uHardness * 0.85, 1.0, dist), uHardness);
            } else if (uTipType == 4) {
                if (dist >= 1.0) discard;
                float edge = 1.0 - smoothstep(clamp(uHardness, 0.0, 0.94), 1.0, dist);
                float bristles = valueNoise(vec2(vLocalPos.x * (16.0 / gScale) + vSeed * 5.0, vLocalPos.y * 4.0));
                float fine = valueNoise(grainCoord * 0.28);
                mask = edge * mix(1.0, smoothstep(0.22, 0.78, bristles * 0.7 + fine * 0.3), max(uGrainStrength, 0.45));
            } else {
                if (dist >= 1.0) discard;
                float inner = clamp(uHardness, 0.0, 0.96);
                mask = 1.0 - smoothstep(inner, 1.0, dist);
                if (uTipType == 1 || uGrainStrength > 0.01) {
                    float tooth = valueNoise(grainCoord * 0.35);
                    float fine = valueNoise(grainCoord * 0.95 + vec2(17.3, 9.1));
                    float grain = smoothstep(0.18, 0.85, tooth * 0.65 + fine * 0.35);
                    mask *= mix(1.0, grain, uGrainStrength);
                }
            }

            vec2 curUv = clamp(
                vec2(vCanvasPos.x / uCanvasSize.x, 1.0 - (vCanvasPos.y / uCanvasSize.y)),
                vec2(0.0),
                vec2(1.0)
            );
            float weight = clamp(mask * vAlpha * uSmudgeStrength, 0.0, 0.98);
            if (uHasSelectionMask == 1) {
                weight *= texture(uSelectionMaskTex, curUv).r;
            }
            if (weight < 0.002) discard;

            vec2 pulledPos = vCanvasPos - vSmudgeDelta;
            vec2 pulledUv = clamp(
                vec2(pulledPos.x / uCanvasSize.x, 1.0 - (pulledPos.y / uCanvasSize.y)),
                vec2(0.0),
                vec2(1.0)
            );

            vec4 dst = texture(uSourceTex, curUv);
            vec4 pulled = texture(uSourceTex, pulledUv);

            if (uAlphaLock == 1) {
                if (dst.a < 0.0001) {
                    fragColor = vec4(0.0);
                } else {
                    vec3 dstRgb = dst.rgb / dst.a;
                    vec3 pulledRgb = pulled.a > 0.0001 ? (pulled.rgb / pulled.a) : dstRgb;
                    float rgbWeight = weight * (pulled.a > 0.0001 ? pulled.a : 0.0);
                    vec3 mixedRgb = mix(dstRgb, pulledRgb, rgbWeight);
                    fragColor = vec4(mixedRgb * dst.a, dst.a);
                }
            } else {
                // Exact linear interpolation in premultiplied RGBA space
                fragColor = mix(dst, pulled, weight);
            }
        }
    """

    /**
     * Fullscreen pass-through quad shader used for FBO-to-FBO compositing and stroke baking.
     */
    const val FULLSCREEN_VERT = """#version 300 es
        precision highp float;

        layout(location = 0) in vec2 aPos;
        layout(location = 1) in vec2 aUv;

        out vec2 vUv;

        void main() {
            vUv = aUv;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
    """

    /**
     * Bakes the active stroke buffer into a layer texture (or previews it without modifying the layer).
     * Supports normal painting, erasing, and Alpha Lock cleanly in premultiplied RGBA.
     */
    const val STROKE_BAKE_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uBaseLayer;
        uniform sampler2D uStrokeLayer;
        uniform sampler2D uSelectionMaskTex;
        uniform float uStrokeOpacity;
        uniform int uIsEraser;
        uniform int uAlphaLock;
        uniform int uHasSelectionMask;

        out vec4 fragColor;

        void main() {
            vec4 dst = texture(uBaseLayer, vUv);
            vec4 src = texture(uStrokeLayer, vUv) * uStrokeOpacity;
            if (uHasSelectionMask == 1) {
                src *= texture(uSelectionMaskTex, vUv).r;
            }

            if (uIsEraser == 1) {
                float keep = clamp(1.0 - src.a, 0.0, 1.0);
                fragColor = dst * keep;
                return;
            }

            if (uAlphaLock == 1) {
                // Preserve destination alpha; only tint existing pixels
                if (dst.a < 0.0001) {
                    fragColor = vec4(0.0);
                } else {
                    vec3 dstRgb = dst.rgb / dst.a;
                    vec3 srcRgb = src.a > 0.0001 ? (src.rgb / src.a) : vec3(0.0);
                    vec3 blended = mix(dstRgb, srcRgb, src.a);
                    fragColor = vec4(blended * dst.a, dst.a);
                }
                return;
            }

            // Standard premultiplied Porter-Duff SrcOver
            fragColor = src + dst * (1.0 - src.a);
        }
    """

    /**
     * Full 16-mode pro layer compositing shader (premultiplied alpha in & out).
     * Also supports optional live active stroke / eraser preview directly on the active layer.
     */
    const val LAYER_COMPOSITE_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uBackdrop;
        uniform sampler2D uLayer;
        uniform sampler2D uActiveStroke;
        uniform sampler2D uLayerMaskTex;
        uniform sampler2D uClipBaseTex;
        uniform sampler2D uClipBaseMaskTex;
        uniform sampler2D uSelectionMaskTex;
        uniform float uLayerOpacity;
        uniform int uBlendMode;
        uniform int uHasActiveStroke;
        uniform int uStrokeOnMask;
        uniform float uStrokeOpacity;
        uniform int uStrokeIsEraser;
        uniform int uAlphaLock;
        uniform int uHasLayerMask;
        uniform int uHasClippingMask;
        uniform float uClipBaseAlphaScale;
        uniform int uHasClipBaseMask;
        uniform int uHasSelectionMask;

        out vec4 fragColor;

        float lum(vec3 c) {
            return dot(c, vec3(0.299, 0.587, 0.114));
        }

        vec3 clipColor(vec3 c) {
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

        vec3 setLum(vec3 c, float l) {
            float d = l - lum(c);
            return clipColor(c + vec3(d));
        }

        float sat(vec3 c) {
            return max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b);
        }

        vec3 setSat(vec3 c, float s) {
            float minC = min(min(c.r, c.g), c.b);
            float maxC = max(max(c.r, c.g), c.b);
            float span = maxC - minC;
            if (span <= 0.0001) return vec3(0.0);
            return ((c - vec3(minC)) / span) * s;
        }

        vec3 blendChannelSoftLight(vec3 b, vec3 s) {
            vec3 d = mix(
                sqrt(max(b, vec3(0.0))),
                ((16.0 * b - 12.0) * b + 4.0) * b,
                step(b, vec3(0.25))
            );
            vec3 low = b - (1.0 - 2.0 * s) * b * (1.0 - b);
            vec3 high = b + (2.0 * s - 1.0) * (d - b);
            return mix(high, low, step(s, vec3(0.5)));
        }

        vec3 applyBlend(vec3 b, vec3 s, int mode) {
            if (mode == 0) return s; // Normal
            if (mode == 1) return b * s; // Multiply
            if (mode == 2) return 1.0 - (1.0 - b) * (1.0 - s); // Screen
            if (mode == 3) { // Overlay
                return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(vec3(0.5), b));
            }
            if (mode == 4) return blendChannelSoftLight(b, s); // Soft Light
            if (mode == 5) { // Hard Light
                return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(vec3(0.5), s));
            }
            if (mode == 6) return min(b + s, vec3(1.0)); // Add (Linear Dodge)
            if (mode == 7) { // Color Dodge
                return vec3(
                    s.r >= 0.999 ? 1.0 : min(1.0, b.r / max(1.0 - s.r, 0.0001)),
                    s.g >= 0.999 ? 1.0 : min(1.0, b.g / max(1.0 - s.g, 0.0001)),
                    s.b >= 0.999 ? 1.0 : min(1.0, b.b / max(1.0 - s.b, 0.0001))
                );
            }
            if (mode == 8) { // Color Burn
                return vec3(
                    s.r <= 0.001 ? 0.0 : 1.0 - min(1.0, (1.0 - b.r) / max(s.r, 0.0001)),
                    s.g <= 0.001 ? 0.0 : 1.0 - min(1.0, (1.0 - b.g) / max(s.g, 0.0001)),
                    s.b <= 0.001 ? 0.0 : 1.0 - min(1.0, (1.0 - b.b) / max(s.b, 0.0001))
                );
            }
            if (mode == 9) return min(b, s); // Darken
            if (mode == 10) return max(b, s); // Lighten
            if (mode == 11) return abs(b - s); // Difference
            if (mode == 12) return setLum(setSat(s, sat(b)), lum(b)); // Hue
            if (mode == 13) return setLum(setSat(b, sat(s)), lum(b)); // Saturation
            if (mode == 14) return setLum(s, lum(b)); // Color
            if (mode == 15) return setLum(b, lum(s)); // Luminosity
            return s;
        }

        void main() {
            vec4 dst = texture(uBackdrop, vUv);
            vec4 src = texture(uLayer, vUv);

            // Apply live unbaked stroke preview directly onto this layer's RGB pixels
            if (uHasActiveStroke == 1 && uStrokeOnMask == 0) {
                vec4 st = texture(uActiveStroke, vUv) * uStrokeOpacity;
                if (uHasSelectionMask == 1) {
                    st *= texture(uSelectionMaskTex, vUv).r;
                }
                if (uStrokeIsEraser == 1) {
                    src = src * clamp(1.0 - st.a, 0.0, 1.0);
                } else if (uAlphaLock == 1) {
                    if (src.a > 0.0001) {
                        vec3 sRgb = src.rgb / src.a;
                        vec3 stRgb = st.a > 0.0001 ? (st.rgb / st.a) : vec3(0.0);
                        src = vec4(mix(sRgb, stRgb, st.a) * src.a, src.a);
                    }
                } else {
                    src = st + src * (1.0 - st.a);
                }
            }

            // Apply non-destructive Layer Mask (with optional live mask stroke preview)
            if (uHasLayerMask == 1) {
                vec4 maskSample = texture(uLayerMaskTex, vUv);
                if (uHasActiveStroke == 1 && uStrokeOnMask == 1) {
                    vec4 st = texture(uActiveStroke, vUv) * uStrokeOpacity;
                    if (uHasSelectionMask == 1) {
                        st *= texture(uSelectionMaskTex, vUv).r;
                    }
                    if (uStrokeIsEraser == 1) {
                        maskSample = maskSample * clamp(1.0 - st.a, 0.0, 1.0);
                    } else {
                        maskSample = st + maskSample * (1.0 - st.a);
                    }
                }
                // Premultiplied mask RGB luminance naturally accounts for both grayscale value and alpha
                float maskFactor = clamp(lum(maskSample.rgb), 0.0, 1.0);
                src *= maskFactor;
            }

            // Apply layer opacity in premultiplied space
            src *= uLayerOpacity;

            // Clip layer output alpha non-destructively to underlying base layer's effective alpha
            if (uHasClippingMask == 1) {
                float clipScale = uClipBaseAlphaScale > 0.0 ? uClipBaseAlphaScale : 1.0;
                float clipAlpha = texture(uClipBaseTex, vUv).a * clipScale;
                if (uHasClipBaseMask == 1) {
                    clipAlpha *= clamp(lum(texture(uClipBaseMaskTex, vUv).rgb), 0.0, 1.0);
                }
                src *= clamp(clipAlpha, 0.0, 1.0);
            }

            if (src.a <= 0.0001) {
                fragColor = dst;
                return;
            }

            if (uBlendMode == 0 || dst.a <= 0.0001) {
                fragColor = src + dst * (1.0 - src.a);
                return;
            }

            vec3 bRgb = dst.rgb / dst.a;
            vec3 sRgb = src.rgb / src.a;
            vec3 blended = clamp(applyBlend(bRgb, sRgb, uBlendMode), 0.0, 1.0);

            // Standard W3C Compositing & Blending formula for premultiplied RGBA
            float outA = src.a + dst.a * (1.0 - src.a);
            vec3 outRgb = (1.0 - dst.a) * src.rgb
                        + (1.0 - src.a) * dst.rgb
                        + src.a * dst.a * blended;
            fragColor = vec4(outRgb, outA);
        }
    """

    /**
     * Renders the final composited canvas quad onto the screen viewport with MVP transform
     * and crisp transparency checkerboard under semi-transparent pixels.
     */
    const val CANVAS_DISPLAY_VERT = """#version 300 es
        precision highp float;

        layout(location = 0) in vec2 aCanvasPos;
        layout(location = 1) in vec2 aUv;

        uniform mat4 uMvpMatrix;

        out vec2 vUv;
        out vec2 vCanvasPos;

        void main() {
            vUv = aUv;
            vCanvasPos = aCanvasPos;
            gl_Position = uMvpMatrix * vec4(aCanvasPos, 0.0, 1.0);
        }
    """

    const val CANVAS_DISPLAY_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;
        in vec2 vCanvasPos;

        uniform sampler2D uCompositeTex;
        uniform float uCheckerSizePx;

        out vec4 fragColor;

        void main() {
            vec4 tex = texture(uCompositeTex, vUv);
            // Transparency checkerboard
            vec2 cell = floor(vCanvasPos / max(uCheckerSizePx, 8.0));
            float parity = mod(cell.x + cell.y, 2.0);
            vec3 checker = mix(vec3(0.78), vec3(0.92), parity);

            // Composite premultiplied canvas over checkerboard
            vec3 finalRgb = tex.rgb + checker * (1.0 - tex.a);
            fragColor = vec4(finalRgb, 1.0);
        }
    """

    /**
     * HSB (Hue -180..180, Saturation -100..100, Brightness -100..100) + 256x1 Tone Curve LUT filter.
     * Preserves premultiplied alpha and respects optional active selection mask.
     */
    const val FILTER_HSB_CURVES_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uSourceTex;
        uniform sampler2D uCurveLutTex;
        uniform sampler2D uSelectionMaskTex;
        uniform int uHasSelectionMask;
        uniform float uHueShift;
        uniform float uSaturation;
        uniform float uBrightness;
        uniform int uHasCurve;

        out vec4 fragColor;

        vec3 rgbToHsv(vec3 c) {
            vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
            vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
            vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
            float d = q.x - min(q.w, q.y);
            float e = 1.0e-10;
            return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
        }

        vec3 hsvToRgb(vec3 c) {
            vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
            vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
            return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
        }

        void main() {
            vec4 src = texture(uSourceTex, vUv);
            if (src.a <= 0.0001) {
                fragColor = vec4(0.0);
                return;
            }
            float sel = uHasSelectionMask == 1 ? texture(uSelectionMaskTex, vUv).r : 1.0;
            if (sel <= 0.001) {
                fragColor = src;
                return;
            }

            vec3 rgb = clamp(src.rgb / src.a, 0.0, 1.0);

            // HSB adjustment
            vec3 hsv = rgbToHsv(rgb);
            hsv.x = fract(hsv.x + uHueShift / 360.0);
            hsv.y = clamp(hsv.y * max(1.0 + uSaturation / 100.0, 0.0), 0.0, 1.0);
            float bri = uBrightness / 100.0;
            if (bri >= 0.0) {
                hsv.z = clamp(hsv.z + bri * (1.0 - hsv.z * 0.25), 0.0, 1.0);
            } else {
                hsv.z = clamp(hsv.z * (1.0 + bri), 0.0, 1.0);
            }
            vec3 adj = hsvToRgb(hsv);

            // 256x1 Tone Curve LUT
            if (uHasCurve == 1) {
                adj.r = texture(uCurveLutTex, vec2(clamp(adj.r, 0.0, 1.0), 0.5)).r;
                adj.g = texture(uCurveLutTex, vec2(clamp(adj.g, 0.0, 1.0), 0.5)).r;
                adj.b = texture(uCurveLutTex, vec2(clamp(adj.b, 0.0, 1.0), 0.5)).r;
            }

            vec3 finalRgb = mix(rgb, clamp(adj, 0.0, 1.0), sel);
            fragColor = vec4(finalRgb * src.a, src.a);
        }
    """

    /**
     * Separable 2-pass Gaussian blur shader (horizontal then vertical) in premultiplied RGBA.
     */
    const val FILTER_BLUR_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uSourceTex;
        uniform sampler2D uSelectionMaskTex;
        uniform int uHasSelectionMask;
        uniform vec2 uTexelSize;
        uniform vec2 uDirection;
        uniform float uRadius;

        out vec4 fragColor;

        void main() {
            vec4 orig = texture(uSourceTex, vUv);
            if (uRadius <= 0.05) {
                fragColor = orig;
                return;
            }
            float sel = uHasSelectionMask == 1 ? texture(uSelectionMaskTex, vUv).r : 1.0;
            if (sel <= 0.001) {
                fragColor = orig;
                return;
            }

            int halfTaps = clamp(int(ceil(uRadius)), 1, 24);
            float stepPx = uRadius / float(halfTaps);
            float sigma = max(uRadius * 0.45, 0.5);
            float invTwoSigma2 = 1.0 / (2.0 * sigma * sigma);

            vec4 acc = orig;
            float weightSum = 1.0;

            for (int i = 1; i <= 24; i++) {
                if (i > halfTaps) break;
                float distPx = float(i) * stepPx;
                float w = exp(-(distPx * distPx) * invTwoSigma2);
                vec2 offset = uDirection * uTexelSize * distPx;
                acc += texture(uSourceTex, clamp(vUv + offset, vec2(0.0), vec2(1.0))) * w;
                acc += texture(uSourceTex, clamp(vUv - offset, vec2(0.0), vec2(1.0))) * w;
                weightSum += 2.0 * w;
            }

            vec4 blurred = acc / weightSum;
            fragColor = mix(orig, blurred, sel);
        }
    """

    /**
     * Unsharp mask / sharpen filter in premultiplied RGBA with optional selection mask.
     */
    const val FILTER_SHARPEN_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uSourceTex;
        uniform sampler2D uSelectionMaskTex;
        uniform int uHasSelectionMask;
        uniform vec2 uTexelSize;
        uniform float uStrength;

        out vec4 fragColor;

        void main() {
            vec4 center = texture(uSourceTex, vUv);
            if (uStrength <= 0.001 || center.a <= 0.0001) {
                fragColor = center;
                return;
            }
            float sel = uHasSelectionMask == 1 ? texture(uSelectionMaskTex, vUv).r : 1.0;
            if (sel <= 0.001) {
                fragColor = center;
                return;
            }

            vec2 dx = vec2(uTexelSize.x, 0.0);
            vec2 dy = vec2(0.0, uTexelSize.y);

            vec4 blur = center * 4.0
                + texture(uSourceTex, clamp(vUv + dx, vec2(0.0), vec2(1.0))) * 2.0
                + texture(uSourceTex, clamp(vUv - dx, vec2(0.0), vec2(1.0))) * 2.0
                + texture(uSourceTex, clamp(vUv + dy, vec2(0.0), vec2(1.0))) * 2.0
                + texture(uSourceTex, clamp(vUv - dy, vec2(0.0), vec2(1.0))) * 2.0
                + texture(uSourceTex, clamp(vUv + dx + dy, vec2(0.0), vec2(1.0)))
                + texture(uSourceTex, clamp(vUv - dx + dy, vec2(0.0), vec2(1.0)))
                + texture(uSourceTex, clamp(vUv + dx - dy, vec2(0.0), vec2(1.0)))
                + texture(uSourceTex, clamp(vUv - dx - dy, vec2(0.0), vec2(1.0)));
            blur /= 16.0;

            vec4 diff = center - blur;
            float outA = clamp(center.a + diff.a * uStrength * 0.5, 0.0, 1.0);
            vec3 outRgb = clamp(center.rgb + diff.rgb * uStrength * 2.2, vec3(0.0), vec3(outA));
            fragColor = mix(center, vec4(outRgb, outA), sel);
        }
    """

    /**
     * GPU Liquify displacement warp shader supporting:
     * 0 = PUSH, 1 = TWIRL_CW, 2 = TWIRL_CCW, 3 = PINCH, 4 = EXPAND.
     */
    const val LIQUIFY_DISPLACE_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uSourceTex;
        uniform sampler2D uSelectionMaskTex;
        uniform int uHasSelectionMask;
        uniform vec2 uCanvasSize;
        uniform vec2 uCenter;
        uniform vec2 uDelta;
        uniform float uRadius;
        uniform float uStrength;
        uniform int uMode;

        out vec4 fragColor;

        void main() {
            vec2 p = vec2(vUv.x * uCanvasSize.x, (1.0 - vUv.y) * uCanvasSize.y);
            vec2 d = p - uCenter;
            float dist = length(d);

            if (dist >= uRadius || uRadius < 1.0) {
                fragColor = texture(uSourceTex, vUv);
                return;
            }

            float t = 1.0 - (dist / uRadius);
            float falloff = t * t * (3.0 - 2.0 * t);
            if (uHasSelectionMask == 1) {
                falloff *= texture(uSelectionMaskTex, vUv).r;
            }

            float factor = falloff * clamp(uStrength, 0.0, 1.0);
            vec2 srcPos = p;

            if (uMode == 0) {
                // PUSH: pull pixels forward along drag delta
                srcPos = p - uDelta * factor;
            } else if (uMode == 1 || uMode == 2) {
                // TWIRL_CW (1) / TWIRL_CCW (2)
                float signDir = (uMode == 1) ? -1.0 : 1.0;
                float angle = signDir * factor * 0.45;
                float c = cos(angle);
                float s = sin(angle);
                srcPos = uCenter + vec2(d.x * c - d.y * s, d.x * s + d.y * c);
            } else if (uMode == 3) {
                // PINCH: contract inward (sample further out)
                srcPos = uCenter + d * (1.0 + factor * 0.35);
            } else if (uMode == 4) {
                // EXPAND: bloat outward (sample closer in)
                srcPos = uCenter + d * (1.0 - factor * 0.35);
            }

            vec2 srcUv = clamp(
                vec2(srcPos.x / uCanvasSize.x, 1.0 - (srcPos.y / uCanvasSize.y)),
                vec2(0.0),
                vec2(1.0)
            );
            fragColor = texture(uSourceTex, srcUv);
        }
    """

    /**
     * Subdivided bilinear 4-corner quad shader for live Free Transform (Uniform, Free, Distort).
     * Vertex attribute:
     *  layout(location = 0) vec2 aGridUv -> normalized (0..1, 0..1) grid coordinates (0=top, 1=bottom)
     */
    const val TRANSFORM_QUAD_VERT = """#version 300 es
        precision highp float;

        layout(location = 0) in vec2 aGridUv;

        uniform vec2 uCanvasSize;
        uniform vec2 uCornerTL;
        uniform vec2 uCornerTR;
        uniform vec2 uCornerBR;
        uniform vec2 uCornerBL;
        uniform vec4 uSrcUvRect;

        out vec2 vUv;

        void main() {
            vec2 topEdge = mix(uCornerTL, uCornerTR, aGridUv.x);
            vec2 botEdge = mix(uCornerBL, uCornerBR, aGridUv.x);
            vec2 canvasPos = mix(topEdge, botEdge, aGridUv.y);

            vec2 ndc = vec2(
                (canvasPos.x / uCanvasSize.x) * 2.0 - 1.0,
                1.0 - (canvasPos.y / uCanvasSize.y) * 2.0
            );
            gl_Position = vec4(ndc, 0.0, 1.0);

            // uSrcUvRect = (uMin, vMin, uMax, vMax) in GL bottom-up UV space (top = vMax, bottom = vMin)
            vUv = vec2(
                mix(uSrcUvRect.x, uSrcUvRect.z, aGridUv.x),
                mix(uSrcUvRect.w, uSrcUvRect.y, aGridUv.y)
            );
        }
    """

    const val TRANSFORM_QUAD_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uSourceTex;

        out vec4 fragColor;

        void main() {
            fragColor = texture(uSourceTex, vUv);
        }
    """

    /**
     * Extracts either the selected cutout (uInvertMask == 0) or stationary unselected background
     * (uInvertMask == 1) from a premultiplied RGBA layer using a single-channel R8 selection mask.
     */
    const val MASK_EXTRACT_FRAG = """#version 300 es
        precision highp float;

        in vec2 vUv;

        uniform sampler2D uSourceTex;
        uniform sampler2D uMaskTex;
        uniform int uInvertMask;

        out vec4 fragColor;

        void main() {
            vec4 src = texture(uSourceTex, vUv);
            float m = texture(uMaskTex, vUv).r;
            float factor = (uInvertMask == 1) ? (1.0 - m) : m;
            fragColor = src * factor;
        }
    """
}
