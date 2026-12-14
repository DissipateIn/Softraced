# Softraced 0.2 - voxel ray tracing for Iris shader packs (Minecraft 26.3, OpenGL + Vulkan)

Softraced is an independent mod (LGPL-3.0-only). It does NOT contain Photonics code. It reads the same pack-side
file formats (`ph_lights.json`, a few `photonics.*` keys) so existing Photonics-style packs can supply light data.

## How it works (all verified against the real Iris 1.12.3 jar's class files, not guessed)
```
SoftracedClient (Fabric)           Iris 1.12.3                      Shader pack
  scan world -> VoxelGrid  ----->   pack's bufferObject.4..8   ---->  softraced/sr_trace.glsl (DDA)
  lights, palette, handheld  GpuUploader/IrisBridge                   deferred4_a.csh  trace direct + GI
  (CPU, tested)             writeToBuffer(slice, bytes)               deferred4_b.csh  denoise + temporal
                                                                      deferred5.fsh    consumes results
```
* No mixins and no Vitrail: the mod only uses public Iris classes: `Iris.getPipelineManager().getPipelineNullable()` ->
  `IrisRenderingPipeline.getStorageBuffers()` -> `ShaderStorageBuffer` -> `RenderSystem.getDevice().createCommandEncoder().writeToBuffer(..)`
  (the exact call Iris uses for its own uniforms). Iris 1.12.3 for 26.3 has a Vulkan backend with compute shaders and SSBOs
  (`VulkanComputePipeline`, `VulkanStorageBuffer`), so the same pack code runs on both OpenGL and Vulkan.
* The pack declares 5 SSBOs (`bufferObject.4..8`, sizes in `SrLayout`). If the mod is absent the buffers stay zero, the magic number
  in the scene buffer is not set, the compute passes write alpha = -1 and the pack falls back to its normal lightmap lighting.
* Features (everything except ReSTIR): voxel block light with importance-sampled lights + shadow rays, **tinted shadows through
  glass/water** (translucent bit-plane), handheld light, one-bounce path-traced **GI** with sun/sky/block-light/emissive bounce,
  spatial + temporal denoising, light data from `ph_lights.json` of the active pack, grid window 256x128x256 around the player.

## What was actually verified here
| Check | Result |
|---|---|
| Core (grid, tracer, translucency, packing, pool exhaustion, light/pack parsing) | compiled with javac, `CoreSelfTest` ALL PASSED |
| GLSL tracer algorithm | transcribed 1:1 to Java (`PackedTracerMirror`) running on the PACKED byte buffers: 0 mismatches / 19978 random rays vs. the reference tracer |
| Java <-> GLSL layout constants | test parses `sr_buffers.glsl` and compares with `SrLayout` |
| Iris-facing code (`iris/*`) | compiled against the real Iris 1.12.3 class files (renderpearl types stubbed from Iris' bytecode) |
| Pack glue | `cpp` preprocessing of all 3 dimensions' `deferred4_a/b.csh` and `deferred5.fsh`, brace/uniform checks |

## What was NOT verified (be honest with yourself before filing bugs)
1. **Never run in Minecraft, never on a GPU.** No GLSL compiler was available: the GLSL has only been preprocessed, never compiled.
   Expect small GLSL/Vulkan-transform errors on first load; the first log tells exactly where.
2. `client/SoftracedClient.java` uses Minecraft 26.x calls from memory (`getMapColor`, `isSolidRender()`, `getLightEmission()`,
   `getMinY()/getMaxY()`, Fabric `ClientChunkEvents`). Not compiled (no Minecraft jar). Likeliest first fixes: those names.
3. `gradle.properties`: `fabric_api_version` is a placeholder; Loom plugin id may differ for unobfuscated 26.x.
4. Light brightness/GI exposure (`SR_LIGHT_UNIT`, the `* 4.0` in BlockLighting, `SR_LIGHT_SCALE`) are my estimates and need in-game tuning.
5. Not implemented: **ReSTIR** (as requested), voxel-level translucent *albedo* in GI, entity/dynamic-object shadows, Distant Horizons LODs
   (they keep the pack's fallback lighting), the `photonics.alphaMode = VOXEL`/`restir*` keys (ignored), per-block-update events
   (the world is re-scanned round-robin, ~0.5 s latency for block changes), only the first handheld item is a light.
6. GI skylight term on bounce hits has no sky-visibility test, so deep interiors can get slight sky leakage.
7. Window = 256x128x256 around the player (pool of 6144 bricks; overflow is dropped and counted, not fatal).

## Setup
1. Mod: put `iris-fabric-1.12.3_mc26.3.jar` in `libs/`, set `fabric_api_version`, `gradle build`. Install the jar next to Iris + Sodium.
2. Pack: use `Derivative-26.4_pre2-Softraced.zip` (this repo's `packkit/` is the pack-side library inside it). For another pack copy
   `packkit/shaders/softraced/`, add the `bufferObject.4..8` + `image.sr_*` lines and the two compute passes (see the Derivative zip).
3. Tests without Gradle: `javac -cp gson.jar -d out src/main/java/dev/softraced/core/*.java src/test/java/dev/softraced/core/*.java && java -cp out:gson.jar dev.softraced.core.CoreSelfTest` (run from this folder).

## Legal
Photonics is all-rights-reserved: nothing was copied. Iris is LGPL-3.0 and is not redistributed here. `ph_lights.json` in the Derivative pack is data
adapted from Photon (GPL-3, credited in the pack), which is the pack's license situation, not the mod's (the mod ships no light data).
