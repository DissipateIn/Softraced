# Softraced

[![Build Softraced](https://github.com/DissipateIn/Softraced/actions/workflows/build.yml/badge.svg)](https://github.com/DissipateIn/Softraced/actions/workflows/build.yml)

Softraced is a client-side Minecraft Java mod that provides a Minecraft-world integration layer for compatible Iris and Oculus shader packs. It scans nearby blocks, voxelizes the scene, selects and tracks light sources, and uploads scene data through shader-storage buffers for use by the included shader integration.

The project is an independent implementation. It is not affiliated with, or derived from, Photonics.

## What is implemented

- 256 x 128 x 256 and optional 512 x 128 x 512 voxel windows
- Opaque, translucent, and partial-block voxel representations
- Collision-outline voxelization for non-cube blocks
- Sparse crossed-plane voxelization for common non-collidable grasses and flowers
- State-aware sparse cutout masks for vines and tall aquatic plants
- Stable world-light selection and two handheld-light slots
- Direct-light ReSTIR and ReSTIR GI shader passes
- World-space GI hit history with receiver-depth/normal validation and material/albedo-aware temporal, spatial, and disocclusion reuse; it reuses direct-reservoir metadata when available to avoid an extra image binding
- Direct-light history validates light identity
- Depth/normal/material/albedo-validated temporal accumulation with motion-weighted history and neighborhood color clipping
- Depth/normal/material/albedo-aware spatial filtering across all three SVGF à-trous stages
- Shared temporal luminance moments and ping-ponged material/albedo history are retained for direct and GI histories
- Three iterative depth/normal-aware à-trous stages filter direct and GI lighting
- Native Softraced light definitions with block- and state-specific overrides
- Resource-pack-derived block colours and optional LabPBR material data
- Custom `.vox` block models and `.vox` world exports
- A settings screen and pack-controlled settings
- Optional background world scanning and GPU packing

The implementation also includes an included shader pack integration under `pack/shaders/` and may be adapted to other packs that provide the required buffer contract.

## Scene upload threading

World and resource access remains on the Minecraft client thread. Immutable column snapshots are processed by the bounded CPU worker, and SSBO payload packing is prepared off-thread while the engine lock protects the voxel state. The worker publishes epoch-tagged updates through a bounded/coalescing handoff; OpenGL and Vulkan buffer writes remain on the renderer thread where the graphics context/command buffer is valid.

When multiple worker results accumulate before submission, pending full-buffer payloads supersede older data for that SSBO, while dirty-range payloads are retained in order so later overlapping writes win. Regression tests cover this handoff in each loader source set.

The measured full-versus-dirty-range CPU benchmark is documented in [VOXEL_UPLOAD_BENCHMARK.md](docs/VOXEL_UPLOAD_BENCHMARK.md). It measures Java packing and direct-memory copy simulation, not GPU transfer latency.

## Project status

This project is experimental.

- Forge 1.20.1 and NeoForge 1.21.1 have compiled successfully in GitHub Actions.
- Core, feature, ReSTIR DI/GI, and pack-layout CPU test suites run for all three loaders.
- Fabric 26.3 now builds and passes its available self-tests in GitHub Actions.
- CI validates Java self-tests, loader builds, and active Softraced compute shaders with `glslangValidator`; it does not establish runtime compatibility on graphics drivers.
- ReSTIR GI uses the exact positive area-to-solid-angle reuse Jacobian without arbitrary upper or lower clamps; all four loader CPU references test analytic distance/cosine ratios, including values beyond the former clamp bounds, plus degenerate, back-facing, and sky cases. This corrects one identified estimator bias but does not make the one-bounce renderer a general unbiased path tracer; difficult-scene visual and runtime validation remain outstanding.
- Temporal filtering now includes luminance moments, material/albedo rejection, and three iterative à-trous stages; runtime visual quality and GPU timing still require testing.

Do not treat a compiled JAR as proof of in-game compatibility.

## Development roadmap

See [ROADMAP.md](ROADMAP.md) for the prioritized plan covering ReSTIR GI,
SVGF, voxel and material upgrades, direct-light importance, performance
scaling, and standalone Softraced rendering improvements.

## Loader support

| Loader | Minecraft | Status |
| --- | --- | --- |
| Forge | 1.20.1 | Compiles and passes available build checks |
| NeoForge | 1.21.1 | Compiles and passes self-tests |
| Fabric | 26.3 | Builds and passes available self-tests; live runtime compatibility is unverified |
| Fabric | 1.21.11 | CI build verified; mod bytecode targets Java 21 |
| Fabric + Vitrail | 26.2 | New and experimental: uploads through Vitrail's Vulkan storage buffers (`vitrail/`). Never run in-game yet |

Runtime integration also depends on the matching shader pipeline. Forge uses Oculus/Iris integration where available, NeoForge requires an Iris-compatible setup, Fabric 26.3 requires Iris, and the Fabric 26.2 build requires [Vitrail Shaders](https://github.com/avpbynf/Vitrail-Shaders) 0.13+ (and Sodium 0.9.x, which Vitrail needs).

## Launcher and mobile-renderer compatibility

Softraced does not depend on a particular Minecraft Java launcher. Use a
launcher that starts the supported Minecraft version and loader with the
required shader pipeline; install the matching Softraced JAR in that instance's
game directory. Launcher branding is not a compatibility boundary.

Android launchers using MobileGL/MobileGlues are renderer-dependent and remain
experimental. The mod detects GLES-backed translation layers independently of
the reported desktop OpenGL version. Desktop-only GPU timestamp profiling is
disabled on those contexts; this does not disable rendering or replace GPU
measurements with CPU timings. Actual shader-pack support still depends on the
renderer correctly implementing the compute-shader, shader-storage-buffer,
image-load/store, synchronization, and GLSL features required by the active
shader pipeline. A successful JAR build is not proof of mobile runtime support.

For a useful compatibility report, include the launcher and version, Minecraft
version, loader, shader pipeline and version, renderer name/version, GPU/driver,
Softraced JAR and shader-pack ZIP versions, and a fresh `latest.log`.

Use the [runtime test matrix](docs/MOBILE_RENDERER_TEST_MATRIX.md) to run and record reproducible launcher, loader, and renderer checks.

## Installation

1. Use the JAR for the loader and Minecraft version you are testing.
2. Install the required loader and shader pipeline dependencies.
3. Place the Softraced JAR in the `mods` folder.
4. Copy the contents of `pack/` into a shader-pack directory, or create a zip containing those contents.
5. Place the shader pack in `shaderpacks/`.
6. Enable the shader pack and keep the pack-side and mod-side window settings aligned.

Softraced remains inactive when the selected shader pack does not declare and size-match the expected SSBO buffers. CPU-side dirty versions track face colours, shape masks, brick indices, occupancy, block IDs, and material palettes independently. Brick-index cells and voxel occupancy/block-ID slots use bounded contiguous byte-range updates when the dirty span is small; large spans fall back to a full-buffer upload. Face colours, shapes, and material palettes remain per-buffer uploads.

## Configuration

Press **K** to open the settings screen. The same screen is available through `/softraced settings`, the Forge mod configuration entry, or Fabric Mod Menu when installed.

Configuration is stored in `config/softraced.json`. The settings screen controls performance mode, lighting trace area, lights per chunk, block update speed, handheld lights, the wide voxel window, foliage tint, texture colours, and background threading.

The wide voxel window must be enabled consistently in both the mod and shader pack and requires a restart.

The included shader pack reads light definitions from
`shaders/softraced_lights.json`; optional user definitions in
`config/softraced_lights.json` override matching pack entries. Both use the
native format:

```json
{
  "format": "softraced",
  "lights": {
    "minecraft:torch": {
      "color": "#ff914c",
      "intensity": 171,
      "radius": 1.1,
      "traced": true
    }
  }
}
```

Legacy Photonics-style `ph_lights.json` definitions and `photonics.*` shader options are no longer supported; migrate custom entries to this format.

Compatible shader packs can expose Softraced settings from `Settings.glsl` using:

- `SR_MOD_PERF_MODE`
- `SR_MOD_TRACE_RADIUS`
- `SR_MOD_LIGHTS_PER_CHUNK`
- `SR_MOD_BLOCK_UPDATE_SPEED`
- `SR_MOD_HANDHELD_LIGHTS`
- `SR_MOD_FOLIAGE_TINT`
- `SR_MOD_TEXTURE_COLORS`

## Commands

- `/softraced settings` opens the settings screen.
- `/softraced reload` reloads configuration and resource-pack-derived block data.
- `/softraced export [radius]` writes a nearby voxel scene to `config/softraced_exports/` as a MagicaVoxel `.vox` file.

## Shader pack integration

The included pack-side contract is documented by the files in:

- `pack/shaders/softraced/`
- `pack/shaders/program/Softraced_*.comp`
- `pack/shaders/Settings.glsl`

A compatible pack must declare the SSBO indices, buffer sizes, and image bindings expected by `SrLayout` and `sr_buffers.glsl`.

The included pack optionally enables confidence-aware direct ReSTIR candidate budgeting with `SR_RESTIR_ADAPTIVE_CANDIDATES` in `pack/shaders/Settings.glsl`. It reduces fresh candidates only when reprojected history passes camera, depth, normal, material/albedo, reservoir-weight, and age validation; invalid history always uses the configured maximum. Disable the define for fixed-budget A/B comparisons. GPU timing and image-quality validation remain pending.

## Building

Java and Gradle requirements are loader-specific:

| Target | Java | Gradle |
| --- | --- | --- |
| Forge 1.20.1 | 17 | 8.8 |
| NeoForge 1.21.1 | 21 | 8.10.2 |
| Fabric 26.3 | 25 | 9.9.0 |
| Fabric 1.21.11 foundation profile | Build runtime 25; mod bytecode 21 | Loom 1.20.2 |
| Vitrail 26.2 | 25 | 9.9.0 (CI passes `-Pfabric_api_version=<latest 26.2>`) |

```sh
cd forge && ./gradlew build
cd ../neoforge && ./gradlew build
cd ../fabric && ./gradlew build
cd ../fabric && ./gradlew build -Ptarget12111=true
cd ../vitrail && ./gradlew build -Pfabric_api_version=<Fabric API version for 26.2>
```

Each loader provides a plain-main self-test task:

```sh
cd forge && ./gradlew selfTest
cd ../neoforge && ./gradlew selfTest
cd ../fabric && ./gradlew selfTest
```

### Compare full and incremental voxel SSBO uploads

Run the deterministic CPU-side benchmark from the Fabric project:

```sh
cd fabric && ./gradlew benchmarkVoxelUploads
```

It compares full repacking/copying with dirty-range repacking/copying at 0%, 1%, 5%, 10%, 25%, 50%, 75%, and 100% changed slots, mixing brick removals with in-place voxel edits so the brick-index, occupancy, and block-ID paths are all exercised. The report includes bytes transferred, upload-operation counts, p50 packing/copy/total times, p95 total time, and effective host-copy throughput. The CSV is written to `fabric/build/reports/voxel-upload-benchmark.csv`; CI runs it and uploads the CSV artifact.

The destination is a simulated direct-memory buffer. These timings measure Java packing and host-side copy cost only; they are **not** OpenGL/Vulkan driver timings or GPU transfer timings. Use the external GPU-capture protocol below for device-level measurements.

### Release all loader builds

From the repository root, dispatch the build workflow on `main` and wait for it
to finish successfully. It builds all five loader targets and creates or
refreshes the version's draft release:

```sh
gh workflow run build.yml --ref main
gh run watch <run-id> --exit-status
```

The workflow command prints a run URL containing `<run-id>`. Once the run
succeeds, publish the generated draft (the command reads the version from
`fabric/gradle.properties`):

```sh
VERSION=$(awk -F= '$1 == "mod_version" { print $2; exit }' fabric/gradle.properties)
gh release edit "v$VERSION" --draft=false --repo DissipateIn/Softraced
```

## Repository layout

- `forge/` - Forge 1.20.1 loader
- `neoforge/` - NeoForge 1.21.1 loader
- `fabric/` - Fabric 26.3 loader (Iris)
- `vitrail/` - Fabric 26.2 loader on Vitrail Shaders (shares the core with the other loaders; only `dev.softraced.vitrail` differs)
- `pack/` - shader pack and pack-side integration
- `.github/workflows/build.yml` - reproducible loader builds

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for development guidance and testing expectations.

## License

The project metadata identifies the Softraced mod sources as [LGPL-3.0-only](LICENSE). Shader-pack and third-party licensing details may differ. Use [pack/license.txt](pack/license.txt) and third-party dependency licenses when distributing derived or bundled builds.
