package dev.softraced.iris;

import java.util.Locale;

/**
 * Conservative OpenGL timer-query gate shared by the Fabric 1.21.11 and 26.3
 * Iris adapters. MobileGL/MobileGlues and ANGLE may expose desktop-looking
 * GL_VERSION strings while translating to GLES; those contexts must not be
 * sent desktop GL_TIMESTAMP queries.
 */
final class GraphicsBackendSupport {
    private GraphicsBackendSupport() {}

    static boolean supportsDesktopTimerQueries(String version, String renderer, String vendor,
                                               String backend, boolean openGl33, boolean arbTimerQuery) {
        if (version == null || version.isBlank()) return false;
        if (backend != null && !backend.equalsIgnoreCase("OpenGL")) return false;
        if (isGlesTranslation(version) || isGlesTranslation(renderer) || isGlesTranslation(vendor)
                || isGlesTranslation(backend)) return false;
        return openGl33 || arbTimerQuery;
    }

    private static boolean isGlesTranslation(String value) {
        if (value == null || value.isBlank()) return false;
        String text = value.toUpperCase(Locale.ROOT);
        return text.contains("OPENGL ES")
                || text.contains("GLES")
                || text.contains("ANGLE")
                || text.contains("MOBILEGL")
                || text.contains("MOBILE GL")
                || text.contains("MOBILEGLUES");
    }

    static String describe(String version, String renderer, String vendor, String backend) {
        return " [version=" + version + ", renderer=" + renderer + ", vendor=" + vendor + ", backend=" + backend + "]";
    }
}
