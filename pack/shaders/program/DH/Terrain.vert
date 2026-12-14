
uniform vec2 taaOffset;
uniform mat4 gbufferModelViewInverse;
#if defined VOXY
	uniform mat4 vxProj;
	#define dhProjection vxProj
#else
	uniform mat4 dhProjection;
#endif

out vec3 tint;

out vec3 flatNormal;
out vec3 worldPos;

flat out uint materialIDs;

out vec2 lightmap;

#include "/lib/Head/Common.inc"

void main() {
	tint = gl_Color.rgb;

	vec2 rawLightmap = max(gl_MultiTexCoord1.xy, gl_MultiTexCoord2.xy);
	lightmap = clamp(max(rawLightmap.x, rawLightmap.y) > 1.0 ? rawLightmap * (1.0 / 240.0) : rawLightmap, 0.0, 1.0);

	flatNormal = normalize(gl_NormalMatrix * gl_Normal);

	vec4 viewPos = gl_ModelViewMatrix * gl_Vertex;
	gl_Position = dhProjection * viewPos;

	worldPos = transMAD(gbufferModelViewInverse, viewPos.xyz);

	#ifdef TAA_ENABLED
		gl_Position.xy += taaOffset * gl_Position.w;
	#endif

	materialIDs = 0u;
	switch(dhMaterialId){
        case DH_BLOCK_LEAVES: case DH_BLOCK_SNOW:
            materialIDs = 7u;
            break;
        case DH_BLOCK_LAVA:
            materialIDs = 15u;
            break;
        case DH_BLOCK_ILLUMINATED:
            materialIDs = 20u;
            break;
    }
}
