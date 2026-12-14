uniform sampler2D snowStateASampler;
uniform sampler2D snowStateBSampler;
uniform vec3 eyePosition;

const float SNOW_SIM_WORLD_SIZE = 104.0;

vec2 SnowSimulationCenter() {
    float texelsPerBlock = 1024.0 / SNOW_SIM_WORLD_SIZE;
    return floor(eyePosition.xz * texelsPerBlock + 0.5) / texelsPerBlock;
}

float SnowCompressionAt(in vec3 worldPosition) {
#ifdef SNOW_PHYSICS
    vec2 uv = (worldPosition.xz - SnowSimulationCenter()) / SNOW_SIM_WORLD_SIZE + 0.5;
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) return 0.0;
    vec2 state;
    if ((frameCounter & 1) == 0) state = textureLod(snowStateBSampler, uv, 0.0).rg;
    else state = textureLod(snowStateASampler, uv, 0.0).rg;
    float relativeHeight = worldPosition.y - eyePosition.y;
    float heightMatch = 1.0 - smoothstep(0.18, 0.48, abs(state.y - relativeHeight));
    return clamp(state.x * heightMatch, 0.0, 1.0);
#else
    return 0.0;
#endif
}

float SnowVolumeHeight(in vec3 worldPosition, in float compression) {
#ifdef SNOW_PHYSICS
    return -compression * SNOW_FOOTPRINT_DEPTH;
#else
    return 0.0;
#endif
}
