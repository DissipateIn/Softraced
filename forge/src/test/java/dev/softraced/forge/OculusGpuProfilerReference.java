package dev.softraced.forge;

/** Plain-main checks for desktop-only Oculus/OpenGL timestamp-query capability gating. */
public final class OculusGpuProfilerReference {
    private OculusGpuProfilerReference() {}

    public static void main(String[] args) {
        check(OculusGpuProfiler.supportsDesktopTimerQueries("4.6.0 NVIDIA", true, false), true,
                "desktop OpenGL 4.6");
        check(OculusGpuProfiler.supportsDesktopTimerQueries("3.2 Mesa", false, true), true,
                "desktop OpenGL with ARB_timer_query");
        check(OculusGpuProfiler.supportsDesktopTimerQueries("OpenGL ES 3.2 MobileGL", true, true), false,
                "OpenGL ES must never use desktop timestamp queries");
        check(OculusGpuProfiler.supportsDesktopTimerQueries(
                "4.6.0 MobileGL 26.11-alpha.2, Direct (GLES) Backend, GIT@a54c7b4", true, true), false,
                "desktop-version compatibility string with GLES backend must be rejected");
        check(OculusGpuProfiler.supportsDesktopTimerQueries("4.6.0 ANGLE (OpenGL ES 3.2)", true, true), false,
                "ANGLE OpenGL ES compatibility string must be rejected");
        check(OculusGpuProfiler.supportsDesktopTimerQueries(null, true, true), false,
                "missing context version");
        check(OculusGpuProfiler.supportsDesktopTimerQueries("3.2 Mesa", false, false), false,
                "desktop OpenGL without timer-query support");
        System.out.println("Oculus GPU timestamp capability reference checks passed.");
    }

    private static void check(boolean actual, boolean expected, String name) {
        if (actual != expected) throw new AssertionError(name + ": expected " + expected + ", got " + actual);
    }
}
