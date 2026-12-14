// Photonics writes its (denoised) indirect / global illumination result through
// this image. It is read back in the deferred lighting pass as `radiosity_indirect`.
writeonly uniform image2D radiosity_indirect_image;

void write_indirect(vec3 color) {
    imageStore(radiosity_indirect_image, ivec2(gl_FragCoord.xy), vec4(color, 1.0));
}
