#include "/Settings.glsl"

layout(location = 0) out vec4 sceneColor;
layout(location = 1) out vec3 albedoData;
layout(location = 2) out vec4 colortex7Out;

/* DRAWBUFFERS:467 */

flat in vec4 tint;
flat in int outlinePass;
in vec2 lightmap;
in vec3 selectionWorldPos;

uniform float frameTimeCounter;

float SelectionHue(vec3 worldPos) {
    float flow = frameTimeCounter * RAINBOW_SELECT_OUTLINE_SPEED;
    float sweep = dot(worldPos, vec3(0.37, 0.53, 0.29));
    float wobble = 0.07 * sin(dot(worldPos, vec3(2.3, 1.9, 2.7)) + frameTimeCounter * 1.3);
    return fract(flow + sweep + wobble);
}

void main() {
    if (tint.a < 0.01) discard;

    #if SELECTION_STYLE == 0
        sceneColor = vec4(tint.rgb, tint.a);
        albedoData = tint.rgb;
    #elif SELECTION_STYLE == 3
        sceneColor = vec4(0.0);
        albedoData = vec3(0.0);
    #else
        sceneColor = vec4(0.0);
        albedoData = vec3(0.0);
    #endif
    colortex7Out = vec4(lightmap, 253.1 / 255.0, 1.0);
    #if SELECTION_STYLE == 3
        uint hueCode = uint(SelectionHue(selectionWorldPos) * 65535.0 + 0.5);
        colortex7Out.xy = vec2(float(hueCode >> 8u), float(hueCode & 255u)) / 255.0;
    #endif
}
