# Softraced (Forge 1.20.1 + Fabric 26.3) - build on GitHub from your phone
1. Create a private repo, upload everything in this folder (check `.github/workflows/build.yml` is there; create it by pasting if not).
2. Actions -> "Build Softraced (Forge 1.20.1 + Fabric 26.3)" -> Run workflow (~5-10 min).
3. Open the run, download the artifacts `softraced-forge-1.20.1-jar` / `softraced-fabric-26.3-jar` (use the jar without "-sources").
4. Shader pack: zip the `pack/` folder contents (or use the Derivative zip) and put it in `shaderpacks/`.
If a job fails, send me the log of the red step. Features: see FEATURES.md.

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

## 0.9.0 – the remaining features
- **Blocklight GI over all lights**: resampled importance sampling (RIS) among every light in range instead of one of the first 32 (`SR_BLOCKLIGHT_GI_SAMPLES`).
- **Normal-map-aware GI** (`SR_GI_NORMALMAP`): cosine weighting uses the mapped normal; ray origin and horizon clamp use the geometric normal rebuilt from depth.
- **Random block model variants**: per-face colours now come from the real `blockstates/*.json` + `models/block/*.json` (random variants averaged by weight, multipart base parts); name guessing remains the fallback.
- **Multi-block models**: `.vox` models up to 32×32×32 (2×2×2 blocks), extending towards +X/+Y/+Z from the placed block; spilled cells appear only where the neighbouring cell is empty.
- Not run in Minecraft; the GLSL changes have never been compiled by a GPU driver.

## 0.9.1
- **Multi-threading** (setting "Multi-threading", `multiThread` in `config/softraced.json`, on by default): world scanning, light selection and GPU data packing run on a background thread; only the OpenGL upload stays on the game thread.
- Pack: the history images are merged (ping-pong halves side by side) so the pack needs 8 images instead of 14. Old Oculus/Iris builds allow only 16 images per pack.

## 0.9.2
- Emitters without a light definition (modded lights, unlisted blocks) now cast a light coloured from their own texture instead of staying dark; the pack replaces the lightmap block light by the traced one, so undefined emitters used to vanish.
