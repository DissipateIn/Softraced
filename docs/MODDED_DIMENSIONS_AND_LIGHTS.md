# Modded dimensions and light-emitter compatibility

## Dimensions

Softraced scans the active client world through the loader adapter; it does not select a world by a hard-coded vanilla dimension ID. The adapter supplies that world's live minimum build height and exclusive maximum build height. The voxel window follows the player vertically and clamps to those bounds, while positions outside the actual build range are treated as air in captured snapshots.

Changing the active client world/dimension invalidates the old voxel grid, pending snapshots, and collected lights before scanning the new world. This prevents stale geometry or lights from leaking across dimension transitions. The same path applies to dimensions registered by mods.

A dimension still needs a renderer/shaderpack combination that exposes the Softraced buffers and passes. This core support does not guarantee compatibility with every dimension-specific renderer, custom sky pipeline, or world-border implementation.

## Modded light-emitting blocks

The platform adapters read the block state's effective light-emission value (rather than checking a vanilla block-name list). This is state-sensitive, so modded blocks whose emission changes with properties can be recognized when their current state reports a positive emission level.

Automatic emitters now accept every positive emission level (1–15), including weak modded sources. Their initial colour is estimated from captured block texture face colours or map colour. The automatic radius remains conservative; use a light definition when a modded source needs a custom colour, radius, intensity, or traced setting.

Create or edit `config/softraced_lights.json`:

```json
{
  "format": "softraced",
  "lights": {
    "examplemod:crystal_lamp": {
      "color": "#79D8FF",
      "intensity": 180,
      "radius": 8,
      "traced": true
    },
    "examplemod:reactor[active=true]": {
      "color": "#FF6A22",
      "intensity": 240,
      "radius": 12,
      "traced": true
    }
  }
}
```

Use a block ID to configure all states, or a full sorted state key to override one state. User definitions override shaderpack definitions. Run `/softraced reload` after changing the file.

## Threading and safety

Live block-state and dimension-bound reads remain on the client thread. Worker threads receive only copied Softraced-owned block descriptions. Do not pass live world, chunk, block-state, block-entity, or registry objects into snapshot processing.

## Validation status

Core self-tests cover weak positive emission levels and existing snapshot/world-height boundary behavior. Loader CI is required before merge. In-game validation is still needed for representative modded dimensions and modded emitter implementations on each loader; a successful compile alone does not prove all third-party mods behave correctly.
