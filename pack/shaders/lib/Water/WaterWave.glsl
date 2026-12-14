float textureSmooth(in vec2 coord) {
	coord += 0.5f;

	vec2 whole = floor(coord);
	vec2 part  = curve(coord - whole);

	coord = whole + part - 0.5f;

	return texture(noisetex, coord * rcp(256.0)).x;
}

float textureSmoothLod(in vec2 coord) {
	coord += 0.5f;

	vec2 whole = floor(coord);
	vec2 part  = curve(coord - whole);

	coord = whole + part - 0.5f;

	return textureLod(noisetex, coord * rcp(256.0), 0.0).x;
}

float WaterHeight(in vec2 p) {
    float wavesTime = frameTimeCounter * 1.2 * WATER_WAVE_SPEED;
	p.y *= 0.8;

    float wave = 0.0;
	wave += textureSmooth((p + vec2(0.0, p.x - wavesTime)) * 0.8);
	wave += textureSmooth((p - vec2(-wavesTime, p.x)) * 1.6) * 0.5;
	wave += textureSmooth((p + vec2(wavesTime * 0.6, p.x - wavesTime)) * 2.4) * 0.2;
	wave += textureSmooth((p - vec2(wavesTime * 0.6, p.x - wavesTime)) * 3.6) * 0.1;

	return wave;
}

float WaterHeightParallax(in vec2 p) {
    float wavesTime = frameTimeCounter * 1.2 * WATER_WAVE_SPEED;
	p.y *= 0.8;

    float wave = 0.0;
	wave += textureSmoothLod((p + vec2(0.0, p.x - wavesTime)) * 0.8);
	wave += textureSmoothLod((p - vec2(-wavesTime, p.x)) * 1.6) * 0.5;
	wave += textureSmoothLod((p + vec2(wavesTime * 0.6, p.x - wavesTime)) * 2.4) * 0.2;
	wave += textureSmoothLod((p - vec2(wavesTime * 0.6, p.x - wavesTime)) * 3.6) * 0.1;

	return wave;
}

vec3 GetWavesNormal(in vec2 position) {
	float wavesCenter = WaterHeight(position);
	float wavesLeft   = WaterHeight(position + vec2(0.04, 0.0));
	float wavesUp     = WaterHeight(position + vec2(0.0, 0.04));

	vec2 wavesNormal = vec2(wavesCenter - wavesLeft, wavesCenter - wavesUp);

	return normalize(vec3(wavesNormal * WATER_WAVE_HEIGHT, 0.5));
}

vec3 FixWaterNormal(in vec3 normal, in vec3 viewPos) {
	vec3 viewDir = normalize(viewPos);
	float facing = dot(normal, viewDir);
	if (facing > -0.015) normal -= viewDir * (facing + 0.015);
	float normalLength = length(normal);
	if (!(normalLength > 1e-5)) return -viewDir;
	return normal / normalLength;
}
