# Contributing

## Before changing code

- Keep the loader-specific adapters separate from the shared core implementation.
- Mirror behavior consistently across `fabric/src/main/java/dev/softraced/core`, `forge/src/main/java/dev/softraced/core`, and `neoforge/src/main/java/dev/softraced/core`.
- Do not describe a shader or loader build as compatible until it has been tested in the target Minecraft version and GPU environment.
- Keep configuration, shader layouts, and documentation synchronized.

## Development

Use the loader-specific pinned wrapper:

```sh
cd forge && ./gradlew build
cd ../neoforge && ./gradlew build
cd ../fabric && ./gradlew build
```

NeoForge and Fabric define plain-main self-test tasks:

```sh
cd neoforge && ./gradlew selfTest
cd ../fabric && ./gradlew selfTest
```

The core test suites validate voxel tracing, packed-buffer layouts, shape rasterization, configuration parsing, light selection, `.vox` handling, and ReSTIR math. They do not substitute for Minecraft, GPU, Iris, Oculus, or shader-driver testing.

## Pull requests

Pull requests should include:

- A concise description of the behavior changed
- The loader and Minecraft version(s) affected
- Validation commands run
- Known untested areas
- Documentation updates for user-visible settings or requirements
