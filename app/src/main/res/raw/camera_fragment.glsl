#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require

precision highp float;
precision mediump sampler3D;

in vec2 vScreenUv;
in vec2 vTexCoord;

uniform samplerExternalOES uCameraTex;
uniform sampler3D uLutTex;
uniform float uLutSize;
uniform float uFilterIntensity;   // 0.0 .. 1.0
uniform float uHasLut;            // 1.0 when a film look is active
uniform float uGrainAmount;       // 0.0 .. 0.12
uniform float uVignetteAmount;    // 0.0 .. 0.55
uniform float uHalationAmount;    // 0.0 .. 0.45 (CineStill 800T red glow)
uniform float uCompareMode;       // 1.0 = bypass filter (hold to compare)
uniform float uFocusPeaking;      // 1.0 = enable real-time Sobel focus peaking
uniform float uExposureEv;        // real-time fine visual EV trim (-2.0 .. 2.0)
uniform float uTime;              // seconds, animates film grain subtly
uniform vec2 uTexelSize;          // 1.0 / vec2(width, height)

out vec4 fragColor;

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

// Trilinear hardware-accelerated 3D LUT lookup with half-texel correction
vec3 applyLut3D(vec3 color) {
    vec3 clamped = clamp(color, 0.0, 1.0);
    float scale = (uLutSize - 1.0) / uLutSize;
    float offset = 0.5 / uLutSize;
    vec3 lutCoord = clamped * scale + offset;
    return texture(uLutTex, lutCoord).rgb;
}

// Subtle warm red-orange bloom around bright highlights (CineStill 800T halation)
vec3 computeHalation(vec2 uv, vec3 baseColor) {
    if (uHalationAmount <= 0.001) return vec3(0.0);
    vec2 stepUv = uTexelSize * 3.5;
    float bright = 0.0;
    bright += smoothstep(0.76, 1.0, luma(texture(uCameraTex, uv + vec2( stepUv.x,  0.0)).rgb));
    bright += smoothstep(0.76, 1.0, luma(texture(uCameraTex, uv + vec2(-stepUv.x,  0.0)).rgb));
    bright += smoothstep(0.76, 1.0, luma(texture(uCameraTex, uv + vec2( 0.0,  stepUv.y)).rgb));
    bright += smoothstep(0.76, 1.0, luma(texture(uCameraTex, uv + vec2( 0.0, -stepUv.y)).rgb));
    bright += smoothstep(0.76, 1.0, luma(texture(uCameraTex, uv + vec2( stepUv.x,  stepUv.y)).rgb));
    bright += smoothstep(0.76, 1.0, luma(texture(uCameraTex, uv + vec2(-stepUv.x, -stepUv.y)).rgb));
    bright /= 6.0;
    float selfLuma = luma(baseColor);
    float ring = max(0.0, bright - selfLuma * 0.35);
    return vec3(1.0, 0.24, 0.10) * ring * uHalationAmount;
}

// Real-time Sobel edge focus peaking (electric yellow/green high-frequency edge mask)
float computeFocusPeaking(vec2 uv) {
    vec2 t = uTexelSize * 1.5;
    float tl = luma(texture(uCameraTex, uv + vec2(-t.x, -t.y)).rgb);
    float tc = luma(texture(uCameraTex, uv + vec2( 0.0, -t.y)).rgb);
    float tr = luma(texture(uCameraTex, uv + vec2( t.x, -t.y)).rgb);
    float ml = luma(texture(uCameraTex, uv + vec2(-t.x,  0.0)).rgb);
    float mr = luma(texture(uCameraTex, uv + vec2( t.x,  0.0)).rgb);
    float bl = luma(texture(uCameraTex, uv + vec2(-t.x,  t.y)).rgb);
    float bc = luma(texture(uCameraTex, uv + vec2( 0.0,  t.y)).rgb);
    float br = luma(texture(uCameraTex, uv + vec2( t.x,  t.y)).rgb);

    float gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
    float gy = -tl - 2.0 * tc - tr + bl + 2.0 * bc + br;
    float mag = length(vec2(gx, gy));
    return smoothstep(0.22, 0.45, mag);
}

void main() {
    vec3 src = texture(uCameraTex, vTexCoord).rgb;

    // Preserve raw camera look when holding Before/After compare
    vec3 color = src;

    if (uCompareMode < 0.5) {
        // Optional halation before LUT for authentic film highlight roll-off
        if (uHasLut > 0.5 && uHalationAmount > 0.001) {
            color = clamp(color + computeHalation(vTexCoord, src) * uFilterIntensity, 0.0, 1.0);
        }

        // True hardware-interpolated 3D LUT film look
        if (uHasLut > 0.5 && uFilterIntensity > 0.001) {
            vec3 graded = applyLut3D(color);
            color = mix(color, graded, clamp(uFilterIntensity, 0.0, 1.0));
        }

        // Subtle organic analog film grain weighted toward midtones
        if (uHasLut > 0.5 && uGrainAmount > 0.001 && uFilterIntensity > 0.01) {
            float g = hash12(vScreenUv * 960.0 + fract(uTime * 17.3) * 100.0) - 0.5;
            float lum = luma(color);
            float midWeight = 4.0 * lum * (1.0 - lum);
            color += vec3(g * uGrainAmount * (0.45 + 0.55 * midWeight) * uFilterIntensity);
        }

        // Optical lens vignette
        if (uHasLut > 0.5 && uVignetteAmount > 0.001 && uFilterIntensity > 0.01) {
            vec2 centered = (vScreenUv - 0.5) * vec2(1.0, 1.15);
            float dist = dot(centered, centered);
            float vig = 1.0 - smoothstep(0.18, 0.78, dist) * uVignetteAmount * uFilterIntensity;
            color *= vig;
        }
    }

    // Subtle real-time EV preview indicator boost if manual EV tweaked (kept minimal; real EV runs in Camera2)
    if (abs(uExposureEv) > 0.01) {
        color = clamp(color * exp2(uExposureEv * 0.08), 0.0, 1.0);
    }

    // Real-time focus peaking overlay in manual/pro mode
    if (uFocusPeaking > 0.5) {
        float peak = computeFocusPeaking(vTexCoord);
        vec3 peakColor = vec3(1.0, 0.84, 0.04); // FrameAI Pro amber peaking
        color = mix(color, peakColor, peak * 0.85);
    }

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
