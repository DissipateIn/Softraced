package dev.softraced.core;

/** Deterministic tests for runtime shader manifest compatibility and legacy fallback. */
public final class ShaderIntegrationContractReference {
    private ShaderIntegrationContractReference() {}
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("Shader integration contract: " + message);
    }
    public static void run() {
        String valid = """
            {"contract":"org.softraced.shader-integration","version":"1.4.2",
             "abi":{"magic":"0x53520001","ssboBindings":{"faces":2,"shapes":3,"brickIndex":4,"occupancy":5,"blockIds":6,"scene":7,"palette":8}},
             "requiredCapabilities":["voxel_lighting","scene_header_validation","ssbo_size_validation","render_thread_gpu_upload"],
             "optionalCapabilities":{
               "restir_direct":{"enabled":true,"fallback":"SIMPLE"},
               "svgf":{"enabled":false,"fallback":"unfiltered"},
               "future_feature":{"enabled":true}
             }}
            """;
        var current = ShaderIntegrationContract.parse(valid);
        check(current.compatible() && !current.legacy(), "accepts supported contract major with newer minor/patch; parser reason: " + current.reason());
        check(current.enabledOptionalCapabilities().contains("restir_direct"), "recognizes enabled optional capability");
        check(!current.enabledOptionalCapabilities().contains("svgf"), "does not advertise explicitly disabled capability");
        check("unfiltered".equals(current.missingOptionalCapabilities().get("svgf")), "retains declared fallback text");
        check(current.missingOptionalCapabilities().containsKey("restir_gi"), "missing optional capability selects fallback");
        check(!current.missingOptionalCapabilities().containsKey("future_feature"), "ignores unknown future optional capability");
        check(ShaderIntegrationContract.parse(null).compatible()
                && ShaderIntegrationContract.parse(null).legacy(), "missing manifest uses legacy ABI validation");
        check(!ShaderIntegrationContract.parse("{broken").compatible(), "malformed manifest fails closed");
        check(!ShaderIntegrationContract.parse(valid.replace("1.4.2", "2.0.0")).compatible(),
                "rejects unsupported contract major");
        check(!ShaderIntegrationContract.parse(valid.replace("1.4.2", "1.beta.2")).compatible(),
                "rejects malformed semantic contract version");
        check(!ShaderIntegrationContract.parse(valid.replace("0x53520001", "0x00000000")).compatible(),
                "rejects incompatible ABI magic");
        check(!ShaderIntegrationContract.parse(valid.replace(",\"ssboBindings\":{\"faces\":2,\"shapes\":3,\"brickIndex\":4,\"occupancy\":5,\"blockIds\":6,\"scene\":7,\"palette\":8}", "")).compatible(),
                "rejects missing SSBO binding map");
        check(!ShaderIntegrationContract.parse(valid.replace("scene\":7", "scene\":9")).compatible(),
                "rejects incompatible SSBO binding map");
        check(!ShaderIntegrationContract.parse(valid.replace(",\"render_thread_gpu_upload\"", "")).compatible(),
                "rejects missing required capability");
    }
}
