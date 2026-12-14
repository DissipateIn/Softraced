// Called by Photonics for every traced light that reaches a surface.
// light.index < 0 => handheld light.
void modify_light(inout Light light, vec3 world_pos) {
    if (light.index < 0) {
        light.color *= HELDLIGHT_BRIGHTNESS;
    } else {
        light.color *= TORCHLIGHT_BRIGHTNESS;
    }
}
