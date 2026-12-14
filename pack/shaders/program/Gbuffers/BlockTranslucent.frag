layout(location = 0) out vec4 sceneColor;
layout(location = 1) out vec3 colortex7Out;

/* DRAWBUFFERS:47 */

#include "/lib/Head/Common.inc"
#include "/lib/Head/Uniforms.inc"
#include "/lib/Head/Functions.inc"

uniform sampler2D tex;

in vec4 tint;
in vec2 texcoord;
in vec2 lightmap;

void main() {
	vec4 albedo = texture(tex, texcoord) * tint;
	if (albedo.a < 0.1) discard;
	float light = max(max(lightmap.x, lightmap.y), 0.02);
	sceneColor = vec4(SRGBtoLinear(albedo.rgb) * light, albedo.a);
	colortex7Out = vec3(lightmap, 254.1 / 255.0);
}
