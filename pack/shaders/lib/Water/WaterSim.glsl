#if !defined INCLUDE_WATER_SIM
#define INCLUDE_WATER_SIM

#define WATER_MAP_SIZE 512
#define WATER_MAP_RES 8.0
#define WATER_RIPPLE_GAIN (WATER_RIPPLE_STRENGTH * 0.3)

uniform sampler2D waterStateASampler;
uniform sampler2D waterStateBSampler;

float WaterStateFetch(in ivec2 cell, in bool fromA) {
	ivec2 texel = cell & (WATER_MAP_SIZE - 1);
	float h = fromA ? texelFetch(waterStateASampler, texel, 0).r : texelFetch(waterStateBSampler, texel, 0).r;
	return (isnan(h) || isinf(h)) ? 0.0 : h;
}

float WaterStateSample(in vec2 worldXZ, in vec2 cameraXZ, in int frame) {
	bool fromA = (frame & 1) == 1;
	vec2 p = worldXZ * WATER_MAP_RES - 0.5;
	ivec2 base = ivec2(floor(p));
	vec2 f = fract(p);
	vec2 cameraCell = floor(cameraXZ * WATER_MAP_RES);

	float sum = 0.0;
	for (int j = 0; j < 2; ++j) {
		for (int i = 0; i < 2; ++i) {
			ivec2 cell = base + ivec2(i, j);
			vec2 rel = abs(vec2(cell) - cameraCell);
			float valid = clamp((float(WATER_MAP_SIZE / 2) - 6.0 - max(rel.x, rel.y)) * 0.125, 0.0, 1.0);
			float w = (i == 0 ? 1.0 - f.x : f.x) * (j == 0 ? 1.0 - f.y : f.y) * valid;
			sum += WaterStateFetch(cell, fromA) * w;
		}
	}

	return sum;
}

#endif
