#include "/Settings.glsl"

#if defined VOXY && !defined DISTANT_HORIZONS
#define DISTANT_HORIZONS
#endif

const float PI = 3.14159265358979323846;
const float rPI = 1.0 / PI;
const float TAU = 6.28318530717958647692;
const float rTAU = 1.0 / TAU;
const float rLOG2 = 1.44269504088896340736;

#define rcp(x) (1.0 / (x))
#define oneMinus(x) (1.0 - (x))
#define expf(x) exp2((x) * rLOG2)
#define max0(x) max((x), 0.0)
#define saturate(x) clamp((x), 0.0, 1.0)
#define clamp16F(x) clamp((x), 0.0, 65535.0)
#define transMAD(m, v) (mat3(m) * (v) + (m)[3].xyz)
#define diagonal2(m) vec2((m)[0].x, (m)[1].y)
#define diagonal3(m) vec3((m)[0].x, (m)[1].y, (m)[2].z)
#define diagonal4(m) vec4(diagonal3(m), (m)[2].w)
#define projMAD(m, v) (diagonal3(m) * (v) + (m)[3].xyz)
#define RawCoord(coord) ivec2((coord) * screenSize)

float maxOf(vec2 v) { return max(v.x, v.y); }
float maxOf(vec3 v) { return max(v.x, max(v.y, v.z)); }
float maxOf(vec4 v) { return max(max(v.x, v.y), max(v.z, v.w)); }
float minOf(vec2 v) { return min(v.x, v.y); }
float minOf(vec3 v) { return min(v.x, min(v.y, v.z)); }
float minOf(vec4 v) { return min(min(v.x, v.y), min(v.z, v.w)); }

float sqr(float x) { return x * x; }
vec2 sqr(vec2 x) { return x * x; }
vec3 sqr(vec3 x) { return x * x; }
vec4 sqr(vec4 x) { return x * x; }
float cube(float x) { return x * x * x; }
vec2 cube(vec2 x) { return x * x * x; }
vec3 cube(vec3 x) { return x * x * x; }
float pow4(float x) { float x2 = x * x; return x2 * x2; }
vec3 pow4(vec3 x) { vec3 x2 = x * x; return x2 * x2; }
float pow5(float x) { return pow4(x) * x; }
vec3 pow5(vec3 x) { return pow4(x) * x; }
float pow16(float x) { float x2 = x * x; x2 *= x2; return x2 * x2; }
float sqrt2(float x) { return sqrt(sqrt(max0(x))); }
vec3 sqrt2(vec3 x) { return sqrt(sqrt(max(x, vec3(0.0)))); }
float curve(float x) { return x * x * (3.0 - 2.0 * x); }
vec2 curve(vec2 x) { return x * x * (3.0 - 2.0 * x); }
vec3 curve(vec3 x) { return x * x * (3.0 - 2.0 * x); }
float dotSelf(vec2 x) { return dot(x, x); }
float dotSelf(vec3 x) { return dot(x, x); }
vec2 sincos(float x) { return vec2(sin(x), cos(x)); }
vec2 cossin(float x) { return vec2(cos(x), sin(x)); }
float remap(float a, float b, float x) { return saturate((x - a) / (b - a)); }

#if defined MC_NORMAL_MAP
void DecodeNormalTex(inout vec3 normalTex) {
    if (maxOf(abs(normalTex)) < 0.003) return;
    normalTex = normalTex * 2.0 - (254.0 / 255.0);
#if TEXTURE_FORMAT == 0
    normalTex.z = sqrt(saturate(1.0 - dot(normalTex.xy, normalTex.xy)));
#else
    normalTex = normalize(normalTex);
#endif
}
#endif

vec2 EncodeNormal(in vec3 sourceNormal) {
    vec3 n = sourceNormal / max(dot(abs(sourceNormal), vec3(1.0)), 1e-8);
    vec2 orientation = mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
    if (n.z <= 0.0) n.xy = (1.0 - abs(n.yx)) * orientation;
    return n.xy * 0.5 + 0.5;
}

vec3 DecodeNormal(in vec2 encodedNormal) {
    vec2 p = encodedNormal * 2.0 - 1.0;
    vec3 n = vec3(p, 1.0 - abs(p.x) - abs(p.y));
    if (n.z <= 0.0) {
        vec2 orientation = mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
        n.xy = (1.0 - abs(n.yx)) * orientation;
    }
    return normalize(n);
}

float PackUnorm2x8(vec2 value) {
    uvec2 q = uvec2(round(clamp(value, 0.0, 1.0) * 255.0));
    uint wordValue = (q.y << 8u) | q.x;
    return float(wordValue) * (1.0 / 65535.0);
}

vec2 UnpackUnorm2x8(float encodedValue) {
    uint wordValue = uint(round(clamp(encodedValue, 0.0, 1.0) * 65535.0));
    return vec2(float(wordValue & 255u), float((wordValue >> 8u) & 255u)) * (1.0 / 255.0);
}

vec3 LinearToSRGB(in vec3 color) {
    vec3 low = color * 12.92;
    vec3 high = 1.055 * pow(max(color, vec3(0.0)), vec3(1.0 / 2.4)) - 0.055;
    return mix(low, high, greaterThan(color, vec3(0.0031308)));
}

vec3 SRGBtoLinear(in vec3 color) {
    vec3 low = color / 12.92;
    vec3 high = pow(max((color + 0.055) / 1.055, vec3(0.0)), vec3(2.4));
    return mix(low, high, greaterThan(color, vec3(0.04045)));
}

float GetLuminance(in vec3 color) {
    return dot(color, vec3(0.2722, 0.6741, 0.0537));
}

vec3 ColorSaturation(in vec3 color, in const float saturation) {
    return mix(vec3(GetLuminance(color)), color, saturation);
}

vec3 Rand(in vec2 coord) {
    float value = sin(dot(coord, vec2(12.9898, 78.233)));
    return fract(value * vec3(43758.5453, 28001.8384, 50849.4141));
}

vec3 Blackbody(in float temperature) {
    float inverseTemperature = 1.0 / max(temperature, 1.0);
    float chromaticityX = ((-0.2661239e9 * inverseTemperature - 0.2343580e6) * inverseTemperature + 0.8776956e3) * inverseTemperature + 0.179910;
    float chromaticityY = ((-1.1063814 * chromaticityX - 1.34811020) * chromaticityX + 2.18555832) * chromaticityX - 0.20219683;
    vec3 tristimulus = vec3(chromaticityX / chromaticityY, 1.0, (1.0 - chromaticityX - chromaticityY) / chromaticityY);
    vec3 linearRGB = vec3(
        dot(tristimulus, vec3(3.2404542, -1.5371385, -0.4985314)),
        dot(tristimulus, vec3(-0.9692660, 1.8760108, 0.0415560)),
        dot(tristimulus, vec3(0.0556434, -0.2040259, 1.0572252))
    );
    return max(linearRGB, vec3(0.0));
}

vec4 textureSmoothFilter(in sampler2D tex, in vec2 coord) {
    vec2 size = vec2(textureSize(tex, 0));
    vec2 pixel = coord * size + 0.5;
    vec2 base = floor(pixel);
    vec2 blend = smoothstep(vec2(0.0), vec2(1.0), fract(pixel));
    return texture(tex, (base + blend - 0.5) / size);
}

vec4 cubic(in float f) {
    float f2 = f * f;
    float f3 = f2 * f;
    return vec4(
        (1.0 - 3.0 * f + 3.0 * f2 - f3) / 6.0,
        (4.0 - 6.0 * f2 + 3.0 * f3) / 6.0,
        (1.0 + 3.0 * f + 3.0 * f2 - 3.0 * f3) / 6.0,
        f3 / 6.0
    );
}

vec4 textureBicubic(in sampler2D tex, in vec2 coord) {
    vec2 size = vec2(textureSize(tex, 0));
    vec2 pixel = coord * size - 0.5;
    vec2 base = floor(pixel);
    vec2 fraction = fract(pixel);
    vec4 cubicX = cubic(fraction.x);
    vec4 cubicY = cubic(fraction.y);
    vec2 weightX = vec2(cubicX.x + cubicX.y, cubicX.z + cubicX.w);
    vec2 weightY = vec2(cubicY.x + cubicY.y, cubicY.z + cubicY.w);
    vec2 sampleX = vec2(
        base.x - 1.0 + cubicX.y / weightX.x,
        base.x + 1.0 + cubicX.w / weightX.y
    );
    vec2 sampleY = vec2(
        base.y - 1.0 + cubicY.y / weightY.x,
        base.y + 1.0 + cubicY.w / weightY.y
    );
    vec2 uvX = (sampleX + 0.5) / size.x;
    vec2 uvY = (sampleY + 0.5) / size.y;
    vec4 lowLeft = texture(tex, vec2(uvX.x, uvY.x));
    vec4 lowRight = texture(tex, vec2(uvX.y, uvY.x));
    vec4 highLeft = texture(tex, vec2(uvX.x, uvY.y));
    vec4 highRight = texture(tex, vec2(uvX.y, uvY.y));
    float blendX = weightX.x / (weightX.x + weightX.y);
    float blendY = weightY.x / (weightY.x + weightY.y);
    vec4 highRow = mix(highRight, highLeft, blendX);
    vec4 lowRow = mix(lowRight, lowLeft, blendX);
    return mix(highRow, lowRow, blendY);
}

vec4 textureBicubicLod(in sampler2D tex, in vec2 coord, in int lod) {
    vec2 size = vec2(textureSize(tex, lod));
    vec2 pixel = coord * size - 0.5;
    vec2 base = floor(pixel);
    vec2 fraction = fract(pixel);
    vec4 cubicX = cubic(fraction.x);
    vec4 cubicY = cubic(fraction.y);
    vec2 weightX = vec2(cubicX.x + cubicX.y, cubicX.z + cubicX.w);
    vec2 weightY = vec2(cubicY.x + cubicY.y, cubicY.z + cubicY.w);
    vec2 sampleX = vec2(
        base.x - 1.0 + cubicX.y / weightX.x,
        base.x + 1.0 + cubicX.w / weightX.y
    );
    vec2 sampleY = vec2(
        base.y - 1.0 + cubicY.y / weightY.x,
        base.y + 1.0 + cubicY.w / weightY.y
    );
    vec2 uvX = (sampleX + 0.5) / size.x;
    vec2 uvY = (sampleY + 0.5) / size.y;
    float mipLevel = float(lod);
    vec4 lowLeft = textureLod(tex, vec2(uvX.x, uvY.x), mipLevel);
    vec4 lowRight = textureLod(tex, vec2(uvX.y, uvY.x), mipLevel);
    vec4 highLeft = textureLod(tex, vec2(uvX.x, uvY.y), mipLevel);
    vec4 highRight = textureLod(tex, vec2(uvX.y, uvY.y), mipLevel);
    float blendX = weightX.x / (weightX.x + weightX.y);
    float blendY = weightY.x / (weightY.x + weightY.y);
    vec4 highRow = mix(highRight, highLeft, blendX);
    vec4 lowRow = mix(lowRight, lowLeft, blendX);
    return mix(highRow, lowRow, blendY);
}
