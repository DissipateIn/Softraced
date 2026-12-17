#version 450 compatibility

#include "/Settings.glsl"

uniform vec2 taaOffset;

out vec2 texcoord;
out vec3 glintViewPos;
out vec3 glintViewNormal;

void main() {
    gl_Position = ftransform();

    #ifdef TAA_ENABLED
        gl_Position.xy += taaOffset * gl_Position.w;
    #endif

    texcoord = mat2(gl_TextureMatrix[0]) * gl_MultiTexCoord0.xy + gl_TextureMatrix[0][3].xy;
    vec4 viewPos = gl_ModelViewMatrix * gl_Vertex;
    glintViewPos = viewPos.xyz;
    glintViewNormal = normalize(gl_NormalMatrix * gl_Normal);
}
