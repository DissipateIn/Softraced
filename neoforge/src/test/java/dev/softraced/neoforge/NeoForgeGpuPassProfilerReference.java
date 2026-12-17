package dev.softraced.neoforge;

/** Plain-main checks for desktop-only OpenGL timestamp-query capability gating. */
public final class NeoForgeGpuPassProfilerReference {
    private NeoForgeGpuPassProfilerReference() {}

    public static void main(String[] args) {
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("4.6.0 NVIDIA", true, false), true,
                "desktop OpenGL 4.6");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("3.2 Mesa", false, true), true,
                "desktop OpenGL with ARB_timer_query");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("OpenGL ES 3.2 MobileGL", true, true), false,
                "OpenGL ES must never use desktop timestamp queries");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries(null, true, true), false,
                "missing context version");
        check(NeoForgeGpuPassProfiler.supportsDesktopTimerQueries("3.2 Mesa", false, false), false,
                "desktop OpenGL without timer-query support");
        System.out.println("NeoForge GPU timestamp capability reference checks passed.");
    }

    private static void check(boolean actual, boolean expected, String name) {
        if (actual != expected) throw new AssertionError(name + ": expected " + expected + ", got " + actual);
    }
}
