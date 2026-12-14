// Derivative marks the player's hand with depth < 0.56 (see GetDepthFix).
bool modify_is_hand() {
    return texelFetch(depthtex1, ivec2(gl_FragCoord.xy), 0).x < 0.56;
}
