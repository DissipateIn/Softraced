# Minecraft launcher and mobile renderer compatibility

## Launcher independence

Softraced is a client-side Minecraft mod, not a launcher plugin. It does not
need separate integrations for Prism Launcher, Modrinth App, ATLauncher,
MultiMC, the official launcher, or Android launchers. The launcher must start
a supported Minecraft version with a supported mod loader and expose the
instance's normal game directory. Softraced uses the loader/game APIs for
configuration, resource packs, shader-pack paths, and mod discovery rather
than assuming one launcher's installation layout.

Compatibility is therefore determined by the runtime tuple:

- Minecraft version and Java runtime;
- mod loader and its version;
- shader pipeline (Iris, Oculus, or Vitrail) and its version;
- graphics API/backend and driver implementation;
- available compute, storage-buffer, image-load/store, and synchronization
  features;
- the shader pack and Softraced mod versions.

A launcher cannot make an unsupported loader, shader pipeline, or graphics
backend compatible merely by launching the game.

## MobileGL / MobileGlues

MobileGL and MobileGlues are renderer implementations/translation layers, not
Minecraft launchers. They may expose desktop-looking OpenGL version strings
while translating commands to OpenGL ES. The Softraced OpenGL timestamp-query
adapters must therefore inspect the version, renderer, vendor, and selected
graphics backend rather than trusting only LWJGL's desktop capability flags.

The Fabric 1.21.11 and 26.3 OpenGL profiling adapters now use a shared
conservative detector. It rejects OpenGL ES, GLES, ANGLE, MobileGL, and
MobileGlues signatures before allocating desktop GL_TIMESTAMP queries.
Forge/Oculus and NeoForge/Iris have equivalent guards. When the desktop
timestamp API is unavailable, GPU profiling disables itself and the normal
shader dispatch continues; CPU submission time is not mislabeled as GPU time.

This guard protects the profiler only. It does not claim that every shader
pipeline or every MobileGL/MobileGlues release supports Softraced's rendering
workload. Runtime shader support must be verified against the actual backend,
including compute shaders, shader-storage buffers, image load/store, barriers,
GLSL preprocessing/compilation, and memory limits. Vitrail uses its separate
Vulkan path and must not be routed through OpenGL capability checks.

## Test and diagnostic requirements

For every new launcher/renderer report, preserve:

1. launcher name and version (including Android launcher build, if applicable);
2. Minecraft version, Java runtime, and loader version;
3. Iris/Oculus/Vitrail version and shader-pack ZIP version;
4. Softraced JAR version and commit;
5. GL version, GL renderer, GL vendor, and selected backend;
6. GPU model/driver and device memory where available;
7. a fresh latest.log from the exact failing session.

CI compilation and pure-Java capability tests are necessary but cannot prove
in-game compatibility. A runtime matrix should cover each supported loader
and at least one desktop OpenGL device plus the target MobileGL and MobileGlues
backends. Record shader compile errors, missing extensions, query fallback,
rendering stability, camera-motion stutter, GUI open/close behavior, and
memory pressure. Do not mark a renderer as supported until those tests pass.

## Current scope

- Launcher-specific code: none required; launchers are treated as instance
  managers.
- OpenGL GPU timing on GLES-backed translation layers: disabled safely.
- Core shader rendering on MobileGL/MobileGlues: experimental and not yet
  runtime-certified.
- Vulkan/Vitrail timing: independent of the OpenGL detector.
