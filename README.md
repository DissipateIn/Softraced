# Softraced

Softraced adds voxel-based direct lighting and one-bounce GI to compatible Iris/Oculus shader packs.

## Supported loaders

- Forge 1.20.1
- NeoForge 1.21.1
- Fabric 26.3

## Installation

1. Install the matching Minecraft loader, Iris or Oculus, and Sodium when required.
2. Download the non-sources jar for your loader from a GitHub Release or GitHub Actions artifact.
3. Put the jar in the `mods` folder.
4. Zip the contents of `pack/` and place the resulting shader pack in `shaderpacks/`.
5. Enable the shader pack and select **Shaders > Softraced** options when needed.

The mod is inactive when the selected shader pack does not declare Softraced's SSBOs.

## Settings

Press **K** to open the settings screen. It can also be opened through `/softraced settings`, Forge's mod configuration screen, or the Fabric Mod Menu configuration button.

Available settings include performance mode, lighting trace area, lights per chunk, block rescan speed, handheld lights, foliage tint, texture colours, wide window, and multi-threading. `config/softraced.json` stores user settings.

The wide window option must match the shader pack's **Wide Voxel Window** setting and requires a restart.

## Commands

- `/softraced settings` — open settings.
- `/softraced reload` — reload configuration and resource-pack textures.
- `/softraced export [radius]` — export the nearby voxel scene as a `.vox` file.

Exports are written to `config/softraced_exports/`.

## Compatible shader packs

The pack must declare Softraced's SSBO and image contracts. This repository's pack includes the required setup. Pack-side integration files are in `pack/shaders/softraced/`.

A shader pack can expose these Softraced settings through `Settings.glsl`:

- `SR_MOD_PERF_MODE`
- `SR_MOD_TRACE_RADIUS`
- `SR_MOD_LIGHTS_PER_CHUNK`
- `SR_MOD_BLOCK_UPDATE_SPEED`
- `SR_MOD_HANDHELD_LIGHTS`
- `SR_MOD_FOLIAGE_TINT`
- `SR_MOD_TEXTURE_COLORS`

Pack values are temporary and are not written to `softraced.json`.

## Building

Use the pinned wrapper for each loader:

```sh
cd forge && ./gradlew build
cd ../neoforge && ./gradlew build
cd ../fabric && ./gradlew build
```
