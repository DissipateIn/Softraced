uniform vec2 taaOffset;

#include "/Settings.glsl"

out vec4 tint;
out vec2 texcoord;
out vec2 lightmap;
out vec3 flatNormal;

void main() {
    tint = gl_Color;
    texcoord = mat2(gl_TextureMatrix[0]) * gl_MultiTexCoord0.xy + gl_TextureMatrix[0][3].xy;
    lightmap = clamp(gl_MultiTexCoord1.xy * (1.0 / 240.0), 0.0, 1.0);

    vec3 viewNormal = gl_NormalMatrix * gl_Normal;
    flatNormal = dot(viewNormal, viewNormal) > 1e-8 ? normalize(viewNormal) : vec3(0.0, 0.0, 1.0);

    vec4 viewPos = gl_ModelViewMatrix * gl_Vertex;
    gl_Position = gl_ProjectionMatrix * viewPos;

    #ifdef TAA_ENABLED
        gl_Position.xy += taaOffset * gl_Position.w;
    #endif
}
