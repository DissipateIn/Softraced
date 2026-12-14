# Building Softraced for Fabric 26.3 (phone-friendly)
Matched to Fabric API 0.169.0+26.3 (needs Fabric Loader >= 0.19.3, Java 25, Iris 1.12.3).
1. Create a private GitHub repo, upload the CONTENTS of this folder (make sure `.github/workflows/build.yml` is there).
2. Actions tab -> "Build Softraced (Fabric 26.3)" -> Run workflow.
3. Download artifact `softraced-fabric-jar`; use the jar WITHOUT "-sources" in its name. Put it in `mods/` with Fabric API and Iris.
The workflow downloads Iris at build time. If the build fails, send me the log of the failed step.
