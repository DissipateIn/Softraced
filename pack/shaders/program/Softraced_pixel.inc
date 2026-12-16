// Shared pixel reconstruction for Softraced compute passes. Needs these declared before inclusion:
// uniforms depthtex1, colortex3, gbufferProjectionInverse, gbufferModelViewInverse, cameraPosition, screenSize, taaOffset
vec3 SrDecodeNormal(vec2 e) {
	vec2 p = e * 2.0 - 1.0;
	vec3 n = vec3(p, 1.0 - abs(p.x) - abs(p.y));
	if (n.z <= 0.0) n.xy = (1.0 - abs(n.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
	return normalize(n);
}
vec2 SrEncodeHistoryNormal(vec3 n) {
	n /= abs(n.x) + abs(n.y) + abs(n.z);
	vec2 p = n.xy;
	if (n.z < 0.0) p = (1.0 - abs(p.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(p, vec2(0.0)));
	return p * 0.5 + 0.5;
}
vec3 SrDecodeHistoryNormal(vec2 encoded) {
	vec2 p = encoded * 2.0 - 1.0;
	vec3 n = vec3(p, 1.0 - abs(p.x) - abs(p.y));
	if (n.z < 0.0) n.xy = (1.0 - abs(n.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
	return normalize(n);
}
// false = sky. Otherwise fills grid-local position, world-space normal and view distance.
bool SrReconstruct(ivec2 px, out vec3 local, out vec3 N, out float dist) {
	float depth = texelFetch(depthtex1, px, 0).x;
	depth += 0.38 * step(depth, 0.56);
	local = vec3(0.0); N = vec3(0.0, 1.0, 0.0); dist = 0.0;
	if (depth >= 0.99999) return false;
	vec2 uv = (vec2(px) + 0.5) / screenSize;
	vec3 ndc = vec3(uv, depth) * 2.0 - 1.0;
	#ifdef TAA_ENABLED
		ndc.xy -= taaOffset;
	#endif
	vec4 v4 = gbufferProjectionInverse * vec4(ndc, 1.0);
	vec3 viewPos = v4.xyz / v4.w;
	vec3 scenePos = mat3(gbufferModelViewInverse) * viewPos + gbufferModelViewInverse[3].xyz;
	N = normalize(mat3(gbufferModelViewInverse) * SrDecodeNormal(texelFetch(colortex3, px, 0).xy));
	local = scenePos + cameraPosition - vec3(srOrigin.xyz);
	dist = length(viewPos);
	return true;
}
