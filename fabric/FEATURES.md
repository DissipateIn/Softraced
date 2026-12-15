# Softraced 0.3 - feature list and honest status

Softraced is an independent mod (own code, own design). It targets the same *public* feature set that the Photonics mod page
advertises. No Photonics source code, decompiled or otherwise, was used.

| Feature (as advertised for Photonics)            | Softraced 0.3                                                                                          | Verified how |
|--------------------------------------------------|---------------------------------------------------------------------------------------------------------|--------------|
| Soft shadows                                     | Light radius jitter on every shadow ray + temporal/spatial denoise (pack passes `deferred4_d`)           | CPU tests for traversal; GLSL not compiled |
| Global illumination                              | One-bounce path-traced diffuse GI, sun + sky + block-light at the hit (pack pass `deferred4_a`)          | GLSL not compiled |
| "3D blocks" (16x16x16 block models)              | Every non-cube block is rasterised from its own collision outline to a 16^3 mask and traced on a sub-grid (stairs, slabs, fences, lanterns ...). Custom MagicaVoxel `.vox` models per block id via `config/softraced.json` -> `blockModels` | Shape raster, sub-voxel DDA vs fine-marching, GLSL-mirror on packed buffers: tests pass |
| Custom models via MagicaVoxel                    | Own `.vox` v150 reader/writer; max 16^3, Z-up (vox z = Minecraft Y)                                      | Round-trip test |
| Colored glass lighting                           | Stained glass / tinted glass / water / ice tint light and shadows (translucent voxels multiply a tint)    | Tint tests |
| Light limit per chunk (default 20, up to 100)    | `maxLightsPerChunk` (1-100, default 20), best lights per 16x16 chunk by intensity/distance, global cap 510 | Unit test |
| Handheld lights                                  | Two reserved slots (main/off hand), toggle `handheldLights` + pack `HELD_TORCHLIGHT`                      | Engine test |
| Stable light slots                               | Lights keep their slot while others come and go (needed for temporal ReSTIR reuse)                       | Unit test |
| ReSTIR lighting mode                             | ReSTIR **direct lighting**: reservoir resampling + temporal + spatial reuse (pack passes b, c). Many lights cost almost nothing. Option `SR_RESTIR`. ReSTIR **GI** is not implemented (GI is plain 1-bounce path tracing) | Estimator unbiasedness/variance tested on CPU; GLSL not compiled |
| Light definitions file (`ph_lights.json`)        | Pack-side file read; user overrides in `config/softraced_lights.json`                                    | Parse test |
| Shader-pack options (`photonics.*` keys)         | `PackConfig` reads handheld/max-lights keys from `shaders.properties`                                     | Parse test |
| Export                                           | `/softraced export [radius]` writes a MagicaVoxel `.vox` to `config/softraced_exports/` (Forge build)  | Writer tested; command unverified |
| Config                                           | `config/softraced.json` (+ `/softraced reload` on Forge). **No in-game config screen.**               | Parse test |
| Schematic export (Litematica/Create formats)     | **Not implemented**                                                                                        | - |
| Native Vulkan compute path (no Iris)             | **Not applicable** - Softraced runs through Iris/Oculus compute shaders                                  | - |

## What has and has not been run
* Run and passing: `CoreSelfTest`, `FeatureSelfTest`, `RestirReference` (voxel grid, tracer, packed-buffer GLSL mirror incl. partial blocks, shapes, lights, config, .vox, engine on a fake world, ReSTIR math).
* Compiled only against hand-written stubs: all Minecraft/Forge/Fabric-facing glue.
* **Never compiled:** all GLSL (no GLSL compiler available offline). Only preprocessed.
* **Never run inside Minecraft.** Expect first-build fixes. Send me the build log / `latest.log`.

## Buffer contract (mod <-> pack)
SSBO 3 shapes (135168 B), 4 brick index (65536), 5 occupancy (1179648), 6 block ids (6291456), 7 scene (24624), 8 palette (131072).
Oculus allows SSBO indices up to 8, which is why everything fits.

## 0.4.1 - features taken from the public Photonics 0.4.0 changelog (own implementation)
| Idea from the changelog | Softraced |
|---|---|
| ReSTIR GI | **Added (`SR_RESTIR_GI`)**: per-pixel indirect-light reservoir (hit point + radiance), temporal + spatial reuse from last frame, visibility check on temporal reuse. Simplified: no Jacobian (slightly biased). Costs ~130 MB extra VRAM at 1080p |
| Visibility validation | Initial direct sample + temporal GI sample are shadow-tested; *not* done after spatial reuse |
| Spatial reuse improvements | Compatibility-gated neighbours (normal + distance), disocclusion repair (`SR_RESTIR_DISOCC`) |
| Voxelise (almost) every block incl. lava, signs, heads | Lava opaque; signs, heads, banners, lanterns, torches, candles, buttons, rails, chains... voxelised from their outline. Plain plants stay empty on purpose |
| Tinting (grass, leaves) | **Removed on request** (plain map colours are used) |
| GI sunlight improvements, separate sun/sky colours | Sun and sky radiance were already separate in the GI path; no new work |
| Player-relative lighting | Light positions are already window-local (relative to the voxel window), so far lights are precise |
| Larger render distance | Window stays 256x128x256 (16 chunks); not configurable yet |
| Random variants, PBR data, per-face textures, multi-block-sized blocks, water voxelisation | **Not implemented** |
| Blocklight GI, normal-map GI, fast history buffer, shadow weight in the denoiser | **Not implemented** |
Shader pass order is now: a trace, b ReSTIR DI initial/temporal, c ReSTIR DI spatial+shade, d ReSTIR GI, e filter.

## 0.5.0 - the rest of the list
| Idea | Softraced 0.5 |
|---|---|
| Larger render distance | **`wideWindow`** in `config/softraced.json` + pack option "Wide Voxel Window": 512x128x512 (32 chunks). About 4x memory (about 25 MB of GPU buffers, 20480-brick pool) and 3x scan budget. Both settings must match, restart the world after changing |
| Blocks larger than 1 block | Outlines taller than 1 (fences, walls, gates: 1.5) spill into the block above |
| Water voxelisation | Water was already voxelised (translucent, tinted) - more than Photonics did |
| Random variants | Not needed: shapes come from the block's outline, so any model variant voxelises the same |
| Per-face textures | **Per-face colours**: new SSBO 2 (block id x 6 faces). Built-in table for logs, crafting table, furnaces, TNT, hay, bookshelf, pumpkin/melon, sandstone ... plus `BlockData.faceColors` for the glue. **No automatic texture sampling** (not possible to verify without the game), grass/leaves have no biome tint |
| PBR data | Roughness per block id is stored in the palette (emission.w). Reserved, **not used by shading yet** |
| Blocklight GI | `SR_BLOCKLIGHT_GI` option (block lights bounce into GI, default on) |
| Fast history buffer | Direct light keeps a fast + slow history; they blend by disagreement (more responsive) |
| Denoiser shadow weight | `SR_DENOISE_SHADOW_WEIGHT` / `SR_SHADOW_WEIGHT`: luminance edge-stopping keeps shadow edges crisp |
| Normal-map GI | **Not added**: GI uses the pack's own normal buffer (colortex3) - it includes normal maps only if the pack writes them there |
| Multi-block *models*, PBR maps from resource packs, per-voxel random variant ids | Not implemented |
Pack SSBOs now: 2 faces (393216), 3 shapes, 4 brick index, 5 occupancy, 6 block ids, 7 scene, 8 palette.

## 0.5.2 - dimensions
* The 128-block-tall voxel window now **follows the player vertically** (it used to start at the world's bottom, so overworld terrain above y=64 was not traced - fixed). Works for any build height, including tall modded dimensions.
* Changing dimension clears the old voxels (`onWorldChanged`).
* Modded dimensions need to be mapped to a pack folder in the pack's `dimension.properties` (template included).

## Settings screen and performance mode (0.6.0)

Open the settings with the **K key** (change it with `settingsKey` in `config/softraced.json`, a GLFW key code; 0 turns the key off). On Forge you can also use **Mods -> Softraced -> Config** or the command `/softraced settings`. Options: performance mode, lights per chunk, handheld lights, block update speed, wide window. **Done** applies and saves to `config/softraced.json`; **Cancel**/Esc discards.

**Performance mode** (`perfMode` 0/1/2) is Softraced's own work-reduction setting. It is not NVIDIA Reflex, AMD Anti-Lag or frame generation:

| Mode | Block rescans/tick | Lights kept | Light re-selection | Min. ticks between GPU uploads |
|---|---|---|---|---|
| Off (full quality) | 100% | 100% | every 4 ticks | 5 |
| Balanced | 50% | 75% | every 6 ticks | 8 |
| Low latency | 25% | 50% | every 10 ticks | 12 |

Lower modes cut CPU/upload spikes, so block and light changes show up a little later. The wide window size is only read at start-up, because it must match the shader pack's buffers (enable "Wide Voxel Window" in the pack too), so changing it in the screen needs a restart.

### Lighting trace area (0.6.1)

`traceRadius` (blocks, 16-256, also in the settings screen as "Lighting trace area") sets how far around you lighting is traced, independent of render distance. Blocks and lights beyond it are not traced; smaller values use less CPU and refresh block changes sooner. It is capped by the voxel window: 128 normally, 256 with `wideWindow` (which needs a restart and the pack's "Wide Voxel Window" option). It cannot exceed the window because the shader pack's buffers have a fixed size.

### Settings inside the shader pack's menu (0.7.0)

A Softraced-compatible pack can show Softraced's own settings on a page of its settings menu (this repo's Derivative pack: **Softraced -> Softraced Mod Settings**). The pack declares options named `SR_MOD_PERF_MODE`, `SR_MOD_TRACE_RADIUS`, `SR_MOD_LIGHTS_PER_CHUNK`, `SR_MOD_BLOCK_UPDATE_SPEED`, `SR_MOD_HANDHELD_LIGHTS` in its `Settings.glsl`. The mod detects them when the pack loads, reads the defaults from `Settings.glsl` and your choices from Iris's options file `shaderpacks/<pack>.txt` (re-checked about every 2 seconds, so changes apply a moment after you press Apply), and uses them instead of the matching `softraced.json` values while that pack is active. Pack values are never written to `softraced.json`; switching to a pack without these options restores your own settings. The mod's own screen (K) then shows those entries greyed out with "[shader pack]" and a status line naming the active pack and whether Softraced is active in it.

To make another pack compatible: add the five `#define SR_MOD_*` lines from this pack's `Settings.glsl`, list them in a screen in `shaders.properties`, and add the Softraced SSBO declarations (see `pack/shaders/softraced/sr_buffers.glsl`). The window size (Wide Voxel Window) is not settable this way because it must match the pack's buffers.

## 0.8.0

- **Grass/leaf tint** is back as an option (`tintFoliage`, default OFF; settings screen entry "Grass/leaf tint"; pack option `SR_MOD_FOLIAGE_TINT`). Fixed plains-like green, not the real biome colour. Changing it applies live.
- **Texture colours and materials** (`textureColors`, default ON; pack option `SR_MOD_TEXTURE_COLORS`): per-face colours are averaged from the block textures of your active resource pack, and roughness/metalness are read from LabPBR `_s` textures when the pack has them. Per-block overrides: `config/softraced_materials.json`, e.g. `{"minecraft:gold_block":{"roughness":0.15,"metallic":1.0}}`. Metals reflect less diffuse light in global illumination. Run `/softraced reload` after changing resource packs.
- **NeoForge 1.21.1** build (`neoforge/`), needs Iris 1.8.14-beta.1 and Sodium 0.8.15 for 1.21.1. Same features as the Forge and Fabric builds.
- **Fabric 26.3**: built against Fabric API 0.169.4+26.3; adds a Mod Menu "Configure" button (Mod Menu 21.0.3) and the `/softraced settings|reload|export` client commands, so all three builds now have the same commands and settings screen.
- Settings screen: two columns.
