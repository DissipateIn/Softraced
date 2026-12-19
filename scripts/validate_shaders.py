#!/usr/bin/env python3
"""Compile active Softraced compute passes with glslangValidator."""

from __future__ import annotations

import json
import math
import pathlib
import re
import shutil
import struct
import subprocess
import tempfile


ROOT = pathlib.Path(__file__).resolve().parents[1]
SHADERS = ROOT / "pack" / "shaders"
PASSES = (
    "Softraced_trace.comp",
    "Softraced_restir_a.comp",
    "Softraced_restir_b.comp",
    "Softraced_restir_gi.comp",
    "Softraced_filter.comp",
    "Softraced_atrous.comp",
)
SOURCE_SUFFIXES = {".glsl", ".inc", ".comp", ".vert", ".frag"}




def validate_direct_reservoir_age_storage() -> None:
    """Mirror the direct reservoir's M + age/64 packing in rgba32f.z."""
    for samples in (0, 1, 4, 12, 20, 31, 44, 84, 156):
        for age in (0, 1, 31, 32, 48, 63):
            stored = float(samples) + float(age) / 64.0
            recovered = struct.unpack("!f", struct.pack("!f", stored))[0]
            decoded_m = math.floor(recovered + 1e-4)
            decoded_age = math.floor((recovered - decoded_m) * 64.0 + 0.5)
            if decoded_m != samples or decoded_age != age:
                raise SystemExit(f"Direct reservoir age metadata lost bits for M={samples}, age={age}")


def validate_gi_metadata_storage() -> None:
    """Mirror the shader's uintBitsToFloat/floatBitsToUint metadata channel."""
    for age in (0, 1, 31, 32, 48, 63):
        for samples in (0, 1, 20, 31):
            payload = (1 << 23) | (samples << 18) | (42 << 12) | (17 << 6) | age
            bits = 0x40000000 | payload
            stored = struct.unpack("!f", struct.pack("!I", bits))[0]
            recovered = struct.unpack("!I", struct.pack("!f", stored))[0]
            decoded = recovered & 0x00FFFFFF
            if not math.isfinite(stored) or recovered != bits:
                raise SystemExit(f"GI reservoir metadata lost bits for age={age}, M={samples}")
            if (decoded & 63) != age or ((decoded >> 18) & 31) != samples:
                raise SystemExit(f"GI reservoir metadata decoded incorrectly for age={age}, M={samples}")
            if ((recovered >> 23) & 255) not in (128, 129):
                raise SystemExit("GI reservoir metadata format tag is not a finite normal float")

def validate_shader_integration_contract() -> None:
    manifest_path = SHADERS / "softraced_integration.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("contract") != "org.softraced.shader-integration" or manifest.get("version") != "1.0.0":
        raise SystemExit("Unsupported Softraced shader integration contract identity/version")
    abi = manifest.get("abi", {})
    if abi.get("magic") != "0x53520001" or abi.get("ssboBindings") != {
        "faces": 2, "shapes": 3, "brickIndex": 4, "occupancy": 5,
        "blockIds": 6, "scene": 7, "palette": 8,
    }:
        raise SystemExit("Shader integration manifest has an incompatible scene magic or SSBO binding map")
    expected_capabilities = {
        "translucent_transmittance": "SR_CAP_TRANSLUCENT_TRANSMITTANCE",
        "restir_direct": "SR_CAP_RESTIR_DIRECT",
        "restir_gi": "SR_CAP_RESTIR_GI",
        "svgf": "SR_CAP_SVGF",
        "handheld_shadow_controls": "SR_CAP_HANDHELD_SHADOW_CONTROLS",
        "enchantment_glint_lighting": "SR_CAP_ENCHANTMENT_GLINT_LIGHTING",
    }
    optional = manifest.get("optionalCapabilities", {})
    if set(optional) != set(expected_capabilities):
        raise SystemExit("Shader integration manifest optional capability set is incomplete or unexpected")
    for key, macro in expected_capabilities.items():
        if optional[key].get("shaderMacro") != macro or not optional[key].get("fallback") or optional[key].get("enabled") is not True:
            raise SystemExit(f"Optional shader capability {key} needs its matching macro and safe fallback")
    layout = (ROOT / "fabric" / "src" / "main" / "java" / "dev" / "softraced" / "core" / "SrLayout.java").read_text(encoding="utf-8")
    java_constants = {
        "BUF_FACES": 2, "BUF_SHAPES": 3, "BUF_BRICK_INDEX": 4,
        "BUF_OCCUPANCY": 5, "BUF_BLOCK_IDS": 6, "BUF_SCENE": 7,
        "BUF_PALETTE": 8, "MAX_LIGHTS": 512, "SCENE_HEADER_VEC4": 3,
        "LIGHT_VEC4": 3, "MAX_PALETTE": 4096,
    }
    for name, expected in java_constants.items():
        match = re.search(r"public static final int " + name + r"\s*=\s*(\d+)", layout)
        if match is None or int(match.group(1)) != expected:
            raise SystemExit(f"SrLayout.{name} does not match shader integration ABI value {expected}")
    if "0x5352_0001" not in layout:
        raise SystemExit("Java SrLayout scene magic does not match shader integration ABI v1")
    shader_properties = (SHADERS / "shaders.properties").read_text(encoding="utf-8")
    for buffer_name, index in abi["ssboBindings"].items():
        declared = re.findall(r"^bufferObject\." + str(index) + r"\s*=\s*(\d+)\s*$", shader_properties, re.MULTILINE)
        expected_sizes = {
            profile["bufferBytes"][buffer_name]
            for profile in abi["profiles"].values()
        }
        if {int(value) for value in declared} != expected_sizes:
            raise SystemExit(f"Shader pack bufferObject.{index} sizes do not match the versioned manifest")
    settings_for_contract = (SHADERS / "Settings.glsl").read_text(encoding="utf-8")
    restir_for_contract = (SHADERS / "softraced" / "sr_restir.glsl").read_text(encoding="utf-8")
    def option_max(name: str) -> int:
        match = re.search(r"^#define " + name + r" [^\n]*\[([^]]+)\]", settings_for_contract, re.MULTILINE)
        if match is None:
            raise SystemExit(f"Missing bounded shader option {name}")
        return max(int(value) for value in match.group(1).split())
    mcap_match = re.search(r"#define SR_RESTIR_MCAP (\d+)", restir_for_contract)
    if mcap_match is None:
        raise SystemExit("Direct ReSTIR represented-sample cap has no explicit default")
    mcap = int(mcap_match.group(1))
    temporal_max = option_max("SR_RESTIR_CANDIDATES") + mcap
    spatial_round_max = (1 + option_max("SR_RESTIR_SPATIAL") + option_max("SR_RESTIR_DISOCC")) * mcap
    max_represented = max(temporal_max, spatial_round_max)
    if "float ownM = min(own.M, SR_RESTIR_MCAP)" not in (SHADERS / "program" / "Softraced_restir_b.comp").read_text(encoding="utf-8"):
        raise SystemExit("Direct ReSTIR must cap the current reservoir proportionally before each spatial merge")
    if max_represented != 156 or manifest.get("temporal", {}).get("directReservoirMaxRepresentedSamples") != max_represented or max_represented >= 256:
        raise SystemExit("Direct reservoir M bound must preserve exact float32 age/64 metadata encoding")
    canonical_buffers = (SHADERS / "softraced" / "sr_buffers.glsl").read_text(encoding="utf-8")
    required_macros = ["SR_CONTRACT_VERSION 1"] + [macro + " 1" for macro in expected_capabilities.values()]
    for macro in required_macros:
        if "#define " + macro not in canonical_buffers:
            raise SystemExit(f"Canonical shader buffer contract is missing {macro}")
    for module in ("fabric", "forge", "neoforge", "vitrail"):
        runtime_contract = (ROOT / module / "src" / "main" / "java" / "dev" / "softraced" / "core" / "ShaderIntegrationContract.java").read_text(encoding="utf-8")
        for capability in expected_capabilities:
            if '"' + capability + '"' not in runtime_contract:
                raise SystemExit(f"{module} runtime contract reader is missing optional capability {capability}")
        if "SUPPORTED_MAJOR = 1" not in runtime_contract or "0x53520001" not in runtime_contract or "manifest absent" not in runtime_contract or "expectedBindings" not in runtime_contract:
            raise SystemExit(f"{module} runtime contract reader must enforce v1 ABI and documented legacy handling")
        reference_test = (ROOT / module / "src" / "test" / "java" / "dev" / "softraced" / "core" / "ShaderIntegrationContractReference.java").read_text(encoding="utf-8")
        feature_test = (ROOT / module / "src" / "test" / "java" / "dev" / "softraced" / "core" / "FeatureSelfTest.java").read_text(encoding="utf-8")
        if "SSBO binding map" not in reference_test or "ShaderIntegrationContractReference.run()" not in feature_test:
            raise SystemExit(f"{module} runtime contract compatibility regression tests are not wired into self-tests")
        module_manifest = json.loads((ROOT / module / "packkit" / "shaders" / "softraced_integration.json").read_text(encoding="utf-8"))
        if module_manifest != manifest:
            raise SystemExit(f"{module} packkit integration manifest differs from the canonical shader contract")
        module_buffers = (ROOT / module / "packkit" / "shaders" / "softraced" / "sr_buffers.glsl").read_text(encoding="utf-8")
        for macro in required_macros:
            if "#define " + macro not in module_buffers:
                raise SystemExit(f"{module} packkit buffer contract is missing {macro}")
    for suffix, shader in zip("abcdefghijk", (
        "Softraced_trace.comp", "Softraced_restir_a.comp",
        "Softraced_restir_b.comp", "Softraced_restir_b.comp", "Softraced_restir_b.comp",
        "Softraced_restir_gi.comp", "Softraced_filter.comp",
        "Softraced_atrous.comp", "Softraced_atrous.comp", "Softraced_atrous.comp", "Softraced_atrous.comp",
    )):
        wrapper = (SHADERS / "world0" / f"deferred4_{suffix}.csh").read_text(encoding="utf-8")
        if f"/program/{shader}" not in wrapper:
            raise SystemExit(f"deferred4_{suffix}.csh does not include its declared contract stage")


def main() -> None:
    validate_shader_integration_contract()
    validate_gi_metadata_storage()
    validate_direct_reservoir_age_storage()
    compiler = shutil.which("glslangValidator")
    if compiler is None:
        raise SystemExit("glslangValidator is required; install the glslang-tools package")

    gi_source = (SHADERS / "program" / "Softraced_restir_gi.comp").read_text(encoding="utf-8")
    lighting_source = (SHADERS / "softraced" / "sr_lighting.glsl").read_text(encoding="utf-8")
    reservoir_source = (SHADERS / "softraced" / "sr_restir_gi.glsl").read_text(encoding="utf-8")
    settings_source = (SHADERS / "Settings.glsl").read_text(encoding="utf-8")
    atrous_source = (SHADERS / "program" / "Softraced_atrous.comp").read_text(encoding="utf-8")
    if "#define SR_RESTIR_GI_MCAP 20" not in settings_source or "#define SR_RESTIR_GI_MAX_AGE 32" not in settings_source or "#define SR_SVGF_PASSES 3" not in settings_source:
        raise SystemExit("ReSTIR GI history cap and SVGF pass count must have documented shader-pack defaults")
    for option in ("SR_MOD_MAIN_HAND_SHADOW 1", "SR_MOD_OFF_HAND_SHADOW 1", "SR_MOD_GLINT_LIGHTING 1", "SR_MOD_GLINT_STRENGTH 4.0"):
        if f"#define {option}" not in settings_source:
            raise SystemExit(f"Missing handheld/glint option default: {option}")
    restir_direct = (SHADERS / "softraced" / "sr_restir.glsl").read_text(encoding="utf-8")
    glint_source = (SHADERS / "program" / "Gbuffers" / "ArmorGlint.frag").read_text(encoding="utf-8")
    glint_vertex = (SHADERS / "program" / "Gbuffers" / "ArmorGlint.vert").read_text(encoding="utf-8")
    if "bool srLightCastsShadow(int slot, SrLight l)" not in lighting_source:
        raise SystemExit("Handheld shadow policy must distinguish stable main/offhand slots")
    if "srLightCastsShadow(pick, l)" not in lighting_source or "srLightCastsShadow(sel, l)" not in lighting_source:
        raise SystemExit("SIMPLE direct and GI block-light paths must use the handheld shadow policy")
    if "srLightCastsShadow(int(r.y), l)" not in restir_direct:
        raise SystemExit("ReSTIR direct visibility must use the handheld shadow policy")
    if "srSampleLight(" not in glint_source or "SR_MOD_GLINT_STRENGTH" not in glint_source:
        raise SystemExit("Armor enchantment glint must receive configurable Softraced dynamic lighting")
    if "glintViewPos" not in glint_vertex or "glintViewNormal" not in glint_vertex:
        raise SystemExit("Armor glint vertex shader must provide position and normal for lighting")
    for module in ("fabric", "forge", "neoforge", "vitrail"):
        module_lighting = (ROOT / module / "packkit" / "shaders" / "softraced" / "sr_lighting.glsl").read_text(encoding="utf-8")
        module_restir = (ROOT / module / "packkit" / "shaders" / "softraced" / "sr_restir.glsl").read_text(encoding="utf-8")
        module_gi = (ROOT / module / "packkit" / "shaders" / "softraced" / "sr_restir_gi.glsl").read_text(encoding="utf-8")
        if "bool srLightCastsShadow(int slot, SrLight l)" not in module_lighting or "srLightCastsShadow(int(r.y), l)" not in module_restir:
            raise SystemExit(f"{module} packkit is missing per-hand ReSTIR/direct shadow policy")
        if "float age;" not in module_restir or "o.age > float(SR_RESTIR_MAX_AGE)" not in module_restir:
            raise SystemExit(f"{module} packkit is missing direct reservoir age expiry")
        if "fract(v.z) * 64.0" not in module_restir or "clamp(r.age, 0.0, 63.0) / 64.0" not in module_restir:
            raise SystemExit(f"{module} packkit direct reservoir age encoding differs from ABI v1")
        if "float age;" not in module_gi or "floatBitsToUint(b.w)" not in module_gi or "0x40000000u" not in module_gi:
            raise SystemExit(f"{module} packkit is missing lossless GI reservoir age metadata")
    for macro in ("SR_ATROUS_READ_SCRATCH", "SR_ATROUS_WRITE_SCRATCH", "SR_ATROUS_COPY_ONLY"):
        if macro not in atrous_source:
            raise SystemExit(f"SVGF ping-pong implementation is missing {macro}")
    for dimension in ("world0", "world-1", "world1"):
        expected = {"h": ("SR_ATROUS_WRITE_SCRATCH", "SR_ATROUS_RADIUS 2"),
                    "i": ("SR_ATROUS_READ_SCRATCH", "SR_ATROUS_RADIUS 4"),
                    "j": ("SR_ATROUS_WRITE_SCRATCH", "SR_ATROUS_RADIUS 8"),
                    "k": ("SR_ATROUS_READ_SCRATCH", "SR_ATROUS_RADIUS 16")}
        for suffix, tokens in expected.items():
            wrapper = (SHADERS / dimension / f"deferred4_{suffix}.csh").read_text(encoding="utf-8")
            if any(token not in wrapper for token in tokens):
                raise SystemExit(f"{dimension}/deferred4_{suffix}.csh has an invalid ping-pong stage")
        for suffix in ("i", "k"):
            wrapper = (SHADERS / dimension / f"deferred4_{suffix}.csh").read_text(encoding="utf-8")
            if "#if SR_SVGF_PASSES ==" not in wrapper or "SR_ATROUS_COPY_ONLY" not in wrapper:
                raise SystemExit(f"{dimension}/deferred4_{suffix}.csh lacks safe copy finalization")
    if "#define SR_SVGF_PASSES 3" not in settings_source or "[1 2 3 4 5]" not in settings_source:
        raise SystemExit("SVGF must preserve the three-pass default and expose 1-5 iterations")
    schedule = (SHADERS / "shaders.properties").read_text(encoding="utf-8")
    if "#elif SR_SVGF_PASSES < 3" in schedule or schedule.count("program.world0/deferred4_i.enabled = false") != 1:
        raise SystemExit("Two-iteration SVGF must keep deferred4_g enabled for its copy/finalize dispatch")
    trace_source = (SHADERS / "program" / "Softraced_trace.comp").read_text(encoding="utf-8")
    if "return srCosineHemisphere(Ng);" not in lighting_source or "float gcos = dot(Ng, gRayDir);" not in trace_source:
        raise SystemExit("ReSTIR GI initial reservoir weight must match its geometric-normal cosine proposal PDF")
    if "vec3 faceWeights = abs(N);" not in lighting_source or "albedo /= max(faceWeightSum, 1e-6);" not in lighting_source:
        raise SystemExit("GI edge/corner shading must blend participating voxel-face albedos by normalized hit-normal weights")
    if "if (dot(N, N) < 0.5) return vec3(0.0);" not in lighting_source or "N = normalize(N);" not in lighting_source:
        raise SystemExit("GI hit shading must reject degenerate normals and normalize edge/corner hit normals")
    if "hitPos = o + dir * h.t;" not in lighting_source or "hitPos = o + dir * 1.0e4;" not in lighting_source or "vec3 gRayOrigin = local + Ng * 0.02;" not in trace_source or "normalize(gHit - gRayOrigin)" not in trace_source:
        raise SystemExit("ReSTIR GI sample hit positions and proposal PDF must use the exact offset ray origin")
    if "temporalConfidence" in gi_source or "sourceConfidence" in gi_source:
        raise SystemExit("ReSTIR GI must not fade accepted reservoir energy with uncorrected motion heuristics")
    if "vec3 Ng = srGiGeometricNormal(px, N);" not in gi_source or "vec3 selectedVisibility = srTransmittance(local + Ng * 0.02, visibilityEnd);" not in gi_source:
        raise SystemExit("ReSTIR GI selected-path visibility must offset from the destination receiver along its geometric normal")
    if "vec3 srGiGeometricNormal(ivec2 px, vec3 N)" not in gi_source or "#ifdef SR_GI_NORMALMAP" not in gi_source or "vec3 gw = normalize(mat3(gbufferModelViewInverse) * gv);" not in gi_source:
        raise SystemExit("ReSTIR GI must reconstruct the geometric normal when normal mapping is enabled")
    if "return false;" not in lighting_source or "all(equal(h.normal, ivec3(0)))" not in lighting_source or "gSampleValid ? 1.0 : 0.0" not in trace_source:
        raise SystemExit("ReSTIR GI must reject zero-normal opaque self-hits instead of encoding them as sky samples")
    transmittance_source = (SHADERS / "softraced" / "sr_trace.glsl").read_text(encoding="utf-8")
    if "bool endpointVoxel = v == v0 || v == vEnd;" not in transmittance_source or "k == SR_KIND_TRANSLUCENT && !endpointVoxel" not in transmittance_source or "if (waterStart || waterEnd)" not in transmittance_source:
        raise SystemExit("Water absorption must include endpoint-voxel segments while opaque and partial endpoint blockers remain excluded")
    if "float srWaterInterfaceReflectance(float cosTheta, bool enteringWater)" not in transmittance_source or "if (sinT2 >= 1.0) return 1.0;" not in transmittance_source or "0.5 * (rs * rs + rp * rp)" not in transmittance_source or "return 1.0 - srWaterInterfaceReflectance(cosTheta, enteringWater);" not in transmittance_source:
        raise SystemExit("Water interfaces must use unpolarized dielectric Fresnel reflectance and preserve total internal reflection")
    if "bool insideWater = srWaterAt(v0, a + d * 1e-5);" not in transmittance_source or "firstWaterState" in transmittance_source:
        raise SystemExit("Water-medium state must be initialized at the ray origin so side-entry Fresnel transmission is not skipped")
    if "any(notEqual(finalHit.normal, ivec3(0)))" not in lighting_source or "any(notEqual(reflectedHit.normal, ivec3(0)))" not in lighting_source or "any(notEqual(cappedHit.normal, ivec3(0)))" not in lighting_source:
        raise SystemExit("Water-refraction GI branches must not shade zero-normal opaque self-hits as arbitrary block faces")
    if "acc.M = own.M;" not in gi_source or "own.M > 0.0 && own.W > 0.0" not in gi_source:
        raise SystemExit("Invalid fresh GI self-hits must not seed the reservoir represented sample count")
    if "srTransmittance(o, hitPos)" in lighting_source or "srTransmittance(o, o + dir * maxDist)" in lighting_source:
        raise SystemExit("ReSTIR GI reservoirs must store outgoing radiance without source-receiver visibility baked in")
    if "srGiSoftClampW" in gi_source or "clamp(J, 0.1, 10.0)" in reservoir_source:
        raise SystemExit("ReSTIR GI must not hard-clamp reservoir weights or area Jacobians")
    if "float storedW = W;" not in gi_source:
        raise SystemExit("ReSTIR GI M-cap must preserve the normalized reservoir weight")
    if "float age;" not in reservoir_source or "0x40000000u" not in reservoir_source or "floatBitsToUint(b.w)" not in reservoir_source or "(q.x << 12u)" not in reservoir_source or "(meta & 63u)" not in reservoir_source:
        raise SystemExit("GI reservoir age must be packed losslessly in the existing 32-bit metadata channel")
    if "t.age += 1.0;" not in gi_source or "n.age += 1.0;" not in gi_source or "SR_RESTIR_GI_MAX_AGE" not in gi_source:
        raise SystemExit("GI temporal and reprojected spatial reservoirs must age and expire")
    if "bool cameraCut =" not in gi_source or "if (!cameraCut && prevClip.w" not in gi_source:
        raise SystemExit("GI temporal reuse must reset after camera cuts")
    direct_pass = (SHADERS / "program" / "Softraced_restir_a.comp").read_text(encoding="utf-8")
    if "bool cameraCut =" not in direct_pass or "if (!cameraCut && prevClip.w" not in direct_pass:
        raise SystemExit("Direct ReSTIR temporal reuse must reset after camera cuts")
    if "SR_RESTIR_MAX_AGE 32" not in settings_source or "prev.age < float(SR_RESTIR_MAX_AGE)" not in direct_pass or "prev.age + 1.0" not in direct_pass:
        raise SystemExit("Direct ReSTIR temporal reuse must age reservoirs and reject expired history")
    if "bool srResMerge(" not in restir_direct or "o.age > float(SR_RESTIR_MAX_AGE)" not in restir_direct:
        raise SystemExit("Direct ReSTIR spatial reuse must reject expired reservoirs")
    if "fract(v.z) * 64.0" not in restir_direct or "clamp(r.age, 0.0, 63.0) / 64.0" not in restir_direct:
        raise SystemExit("Canonical direct reservoir age encoding differs from ABI v1")
    spatial_pass = (SHADERS / "program" / "Softraced_restir_b.comp").read_text(encoding="utf-8")
    if "sameSurface" not in direct_pass or "history.a > 0.0" not in direct_pass or "abs(history.a - expectedDepth) <= max(0.1, 0.02 * expectedDepth)" not in direct_pass or "dot(prev.surfaceNormal, N) >= 0.85" not in direct_pass or "srMaterialMatches(pq, even, px)" not in direct_pass:
        raise SystemExit("Direct ReSTIR temporal history must validate depth, normal, material, and valid reprojection")
    if "float(SR_RESTIR_SPATIAL_RADIUS)" not in spatial_pass or "float(SR_RESTIR_DISOCC_RADIUS)" not in spatial_pass or "if (own.M < 3.0)" not in spatial_pass:
        raise SystemExit("Direct ReSTIR spatial and disocclusion searches must honor their configured radii and low-history gate")
    if "srResMerge(r, srLoadSpatial(q, even)" not in spatial_pass:
        raise SystemExit("Sequential direct ReSTIR neighbors must pass through the age-aware reservoir merge")
    if "sr_spatial_res_image" not in spatial_pass or "SR_RESTIR_SPATIAL_ROUND == 3" not in spatial_pass:
        raise SystemExit("Direct ReSTIR rounds must ping-pong through an intermediate reservoir image")
    if "ownSelected" not in spatial_pass or "r.age = own.age" not in spatial_pass:
        raise SystemExit("Direct ReSTIR spatial reuse must preserve the selected reservoir's temporal age")
    if "#define SR_RESTIR_SPATIAL_ROUNDS 1" not in settings_source or "[1 2 3]" not in settings_source:
        raise SystemExit("Direct ReSTIR must expose one to three sequential spatial rounds")
    if "[4 8 10 12 16 20 24]" not in settings_source:
        raise SystemExit("Direct ReSTIR spatial radius options must include the Photonics 10-pixel radius")
    spatial_schedule = (SHADERS / "shaders.properties").read_text(encoding="utf-8")
    if "#if SR_RESTIR_SPATIAL_ROUNDS > 1\nimage.sr_spatial_res_image" not in spatial_schedule or "deferred4_d.enabled" not in spatial_schedule or "deferred4_e.enabled" not in spatial_schedule:
        raise SystemExit("Direct ReSTIR intermediate image and optional spatial dispatches must be declared")

    buffers_source = (SHADERS / "softraced" / "sr_buffers.glsl").read_text(encoding="utf-8")
    if "srEye.w > 0.5" not in buffers_source:
        raise SystemExit("Softraced shader passes must honor the GUI-active flag in the scene SSBO")

    # The loader-specific packkits ship their own shader templates. Keep every copy in sync
    # with the canonical pack so GUI pause cannot silently regress on one loader profile.
    for module in ("fabric", "forge", "neoforge", "vitrail"):
        template = ROOT / module / "packkit" / "shaders" / "softraced" / "sr_buffers.glsl"
        if not template.is_file() or "srEye.w > 0.5" not in template.read_text(encoding="utf-8"):
            raise SystemExit(f"{module} packkit must honor the GUI-active flag in the scene SSBO")

    with tempfile.TemporaryDirectory(prefix="softraced-glsl-") as temp:
        include_root = pathlib.Path(temp)
        for source in SHADERS.rglob("*"):
            if not source.is_file() or source.suffix not in SOURCE_SUFFIXES:
                continue
            destination = include_root / source.relative_to(SHADERS)
            destination.parent.mkdir(parents=True, exist_ok=True)
            text = source.read_text(encoding="utf-8")
            # Iris uses pack-rooted include paths; glslang resolves ordinary include paths.
            text = re.sub(r'(#\s*include\s+")/', r"\1", text)
            destination.write_text(text, encoding="utf-8")

        settings_copy = include_root / "Settings.glsl"
        settings_original = settings_copy.read_text(encoding="utf-8")
        for shader in PASSES:
            variants = [("", "")]
            if shader == "Softraced_atrous.comp":
                variants = [
                    ("_history_to_scratch_r2", "#define SR_ATROUS_WRITE_SCRATCH\n#define SR_ATROUS_RADIUS 2\n"),
                    ("_scratch_to_history_r4", "#define SR_ATROUS_READ_SCRATCH\n#define SR_ATROUS_RADIUS 4\n"),
                    ("_history_to_scratch_r8", "#define SR_ATROUS_WRITE_SCRATCH\n#define SR_ATROUS_RADIUS 8\n"),
                    ("_scratch_to_history_r16", "#define SR_ATROUS_READ_SCRATCH\n#define SR_ATROUS_RADIUS 16\n"),
                    ("_copy_scratch_to_history", "#define SR_ATROUS_READ_SCRATCH\n#define SR_ATROUS_COPY_ONLY\n"),
                ]
            if shader == "Softraced_restir_b.comp":
                variants = [
                    (f"_round{round_index}_of_{round_count}",
                     f"#define SR_RESTIR_SPATIAL_ROUND {round_index}\n", round_count)
                    for round_count in (1, 2, 3)
                    for round_index in range(1, round_count + 1)
                ]
            else:
                variants = [(suffix, defines, None) for suffix, defines in variants]
            resolution_variants = (
                [(100, ""), (75, "_scale75"), (50, "_scale50")]
                if shader in ("Softraced_trace.comp", "Softraced_restir_gi.comp", "Softraced_filter.comp")
                else [(100, "")]
            )
            for suffix, defines, round_count in variants:
                for gi_scale, scale_suffix in resolution_variants:
                    scaled_settings, replacements = re.subn(
                        r"(?m)^#define SR_GI_RENDER_SCALE \d+",
                        f"#define SR_GI_RENDER_SCALE {gi_scale}",
                        settings_original,
                        count=1,
                    )
                    if replacements != 1:
                        raise SystemExit("Shader validation requires the SR_GI_RENDER_SCALE setting")
                    if round_count is not None:
                        scaled_settings, replacements = re.subn(
                            r"(?m)^#define SR_RESTIR_SPATIAL_ROUNDS \d+",
                            f"#define SR_RESTIR_SPATIAL_ROUNDS {round_count}",
                            scaled_settings,
                            count=1,
                        )
                        if replacements != 1:
                            raise SystemExit("Shader validation requires the SR_RESTIR_SPATIAL_ROUNDS setting")
                    settings_copy.write_text(scaled_settings, encoding="utf-8")
                    wrapper = include_root / "program" / f"__ci_{shader}{suffix}{scale_suffix}"
                    wrapper.write_text(
                        "#version 430 core\n"
                        "#extension GL_GOOGLE_include_directive : require\n"
                        "#define SOFTRACED_ENABLED\n"
                        "#define IS_OVERWORLD\n"
                        "#define TAA_ENABLED\n"
                        + defines
                        + f'#include "program/{shader}"\n',
                        encoding="utf-8",
                    )
                    output = wrapper.with_suffix(".spv")
                    print(f"Compiling {shader}{suffix}{scale_suffix}", flush=True)
                    subprocess.run(
                        [
                            compiler, "-G", "-S", "comp", f"-I{include_root}",
                            "--auto-map-bindings", "--auto-map-locations",
                            "-o", str(output), str(wrapper),
                        ],
                        check=True,
                        cwd=ROOT,
                    )
        settings_copy.write_text(settings_original, encoding="utf-8")
        # Compile the armor-glint shaders too: they share the voxel tracer and SSBO lighting path.
        for stage, source in (("vert", "ArmorGlint.vert"), ("frag", "ArmorGlint.frag")):
            wrapper = include_root / ("__ci_armor_glint." + stage)
            shader_source = (include_root / "program" / "Gbuffers" / source).read_text(encoding="utf-8")
            settings_source_for_glint = (include_root / "Settings.glsl").read_text(encoding="utf-8")
            lighting_source_for_glint = (include_root / "softraced" / "sr_lighting.glsl").read_text(encoding="utf-8")
            trace_source_for_glint = (include_root / "softraced" / "sr_trace.glsl").read_text(encoding="utf-8")
            buffers_source_for_glint = (include_root / "softraced" / "sr_buffers.glsl").read_text(encoding="utf-8")
            trace_source_for_glint = trace_source_for_glint.replace('#include "softraced/sr_buffers.glsl"', buffers_source_for_glint)
            lighting_source_for_glint = lighting_source_for_glint.replace('#include "softraced/sr_trace.glsl"', trace_source_for_glint)
            shader_source = shader_source.replace('#include "Settings.glsl"', settings_source_for_glint)
            shader_source = shader_source.replace('#include "softraced/sr_lighting.glsl"', lighting_source_for_glint)
            wrapper.write_text(
                "#version 450 compatibility\n"
                "#extension GL_GOOGLE_include_directive : require\n"
                "#define IS_OVERWORLD\n"
                + shader_source,
                encoding="utf-8",
            )
            print("Compiling armor glint " + stage, flush=True)
            subprocess.run([compiler, "-S", stage, f"-I{include_root}", str(wrapper)], check=True, cwd=ROOT)


if __name__ == "__main__":
    main()
