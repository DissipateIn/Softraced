package dev.softraced.neoforge;

/** Plain-main checks for desktop-only OpenGL timestamp-query capability gating. */
public final class NeoForgeGpuPassProfilerReference {
    private NeoForgeGpuPassProfilerReference() {}

    public static void main(String[] args) {
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("4.6.0 NVIDIA", "NVIDIA GeForce", "NVIDIA", true, false), true,
                "desktop OpenGL 4.6");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("3.2 Mesa", "Mesa", "Mesa", false, true), true,
                "desktop OpenGL with ARB_timer_query");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("OpenGL ES 3.2 MobileGL", "Mali", "ARM", true, true), false,
                "OpenGL ES must never use desktop timestamp queries");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries(
                "4.6.0 MobileGL 26.11-alpha.2, Direct (GLES) Backend, GIT@a54c7b4",
                "Espryt (MobileGL Core) (Mali-G720 MC7)", "MobileGL", true, true), false,
                "desktop-version compatibility string with GLES backend must be rejected");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("4.6.0 ANGLE (OpenGL ES 3.2)", "ANGLE", "Google", true, true), false,
                "ANGLE OpenGL ES compatibility string must be rejected");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries(
                "4.6.0 MobileGlues", "MobileGlues renderer", "MobileGlues", true, true), false,
                "MobileGlues renderer must not use desktop timer queries");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries(null, "unknown", "unknown", true, true), false,
                "missing context version");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("3.2 Mesa", "Mesa", "Mesa", false, false), false,
                "desktop OpenGL without timer-query support");
        System.out.println("NeoForge GPU timestamp capability reference checks passed.");
    }

    private static void check(boolean actual, boolean expected, String name) {
        if (actual != expected) throw new AssertionError(name + ": expected " + expected + ", got " + actual);
    }
}
