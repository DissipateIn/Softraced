# Softraced for Forge 1.20.1 (Oculus)

Independent voxel ray tracing for Iris-style shader packs. Same design and same pack-side contract as the Fabric/26.3 build
(see packkit/ and the Derivative-26.4_pre2-Softraced.zip pack): the mod scans the world into a sparse voxel grid, uploads it into
five shader-pack SSBOs (`bufferObject.4..8`) and the pack's compute passes do the tracing. No Photonics code is used or ported.

## Build (the jar cannot be hand-compiled: Forge 1.20.1 production uses obfuscated names, ForgeGradle's reobfJar must run)
* Easiest, also from a phone: push this folder to a GitHub repo -> Actions -> "Build Softraced (Forge 1.20.1)" -> Run workflow ->
  download the artifact `softraced-forge-jar`. No libs/ jars are needed to build (Oculus is accessed by reflection).
* Locally: JDK 17 + Gradle 8.x, then `gradle build`; the jar is in build/libs/ (the one WITHOUT a classifier is the reobfuscated one).

## Install
Forge 1.20.1 (47.x) + Embeddium 0.3.31 + Oculus 1.8.0 + this jar, shader pack = `Derivative-26.4_pre2-Softraced.zip`.
Needs OpenGL 4.3+ (compute shaders + SSBO).

## What was verified here
* `core` (grid, tracer, packing, light/pack parsing): compiled at Java 17, CoreSelfTest ALL PASSED (incl. GLSL-mirror vs reference tracer).
* Oculus access: every reflected member name read from the real oculus-mc1.20.1-1.8.0.jar via javap
  (Iris.getPipelineManager, PipelineManager.getPipelineNullable, IrisRenderingPipeline.shaderStorageBufferHolder [private, no getter],
  ShaderStorageBufferHolder.getBufferIndex(int) -> GL id, Iris.getCurrentPackName/getShaderpacksDirectory). Oculus allows SSBO indices <= 8: ours are 4..8.
* Forge/Minecraft code: compiled only against hand-written stubs of the 1.20.1 official-mapping API -> the first Gradle build is the first real compile.

## Not verified / not done
Never run in Minecraft; GLSL never compiled (see DESIGN notes in the 26.3 project); no ReSTIR; Distant Horizons LODs unsupported;
exposure of block light / GI needs in-game tuning (Shaders > Softraced sliders).

## 0.3 additions
Config in `config/softraced.json` (created on first start), user lights in `config/softraced_lights.json`, custom 3D block models in
`config/softraced_models/*.vox` (mapped in `blockModels`). Commands: `/softraced reload`, `/softraced export [radius]`.
Use the Derivative Softraced pack from this release (SSBO 3 + ReSTIR passes). See FEATURES.md.
