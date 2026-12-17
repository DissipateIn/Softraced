#!/usr/bin/env python3
"""Compile active Softraced compute passes with glslangValidator."""

from __future__ import annotations

import pathlib
import re
import shutil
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
SOURCE_SUFFIXES = {".glsl", ".inc", ".comp"}


def main() -> None:
    compiler = shutil.which("glslangValidator")
    if compiler is None:
        raise SystemExit("glslangValidator is required; install the glslang-tools package")

    gi_source = (SHADERS / "program" / "Softraced_restir_gi.comp").read_text(encoding="utf-8")
    lighting_source = (SHADERS / "softraced" / "sr_lighting.glsl").read_text(encoding="utf-8")
    reservoir_source = (SHADERS / "softraced" / "sr_restir_gi.glsl").read_text(encoding="utf-8")
    settings_source = (SHADERS / "Settings.glsl").read_text(encoding="utf-8")
    atrous_source = (SHADERS / "program" / "Softraced_atrous.comp").read_text(encoding="utf-8")
    if "#define SR_RESTIR_GI_MCAP 20" not in settings_source or "#define SR_SVGF_PASSES 3" not in settings_source:
        raise SystemExit("ReSTIR GI history cap and SVGF pass count must have documented shader-pack defaults")
    if "defined SR_ATROUS_FINAL_SECOND" not in atrous_source:
        raise SystemExit("Two-pass SVGF must write its second iteration directly to the final history buffer")
    for dimension in ("world0", "world-1", "world1"):
        second_pass = (SHADERS / dimension / "deferred4_f.csh").read_text(encoding="utf-8")
        if "#if SR_SVGF_PASSES == 2" not in second_pass or "#define SR_ATROUS_FINAL_SECOND" not in second_pass:
            raise SystemExit(f"{dimension} must support a final second SVGF pass")
    trace_source = (SHADERS / "program" / "Softraced_trace.comp").read_text(encoding="utf-8")
    if "return srCosineHemisphere(Ng);" not in lighting_source or "float gcos = dot(Ng, gRayDir);" not in trace_source:
        raise SystemExit("ReSTIR GI initial reservoir weight must match its geometric-normal cosine proposal PDF")
    if "temporalConfidence" in gi_source or "sourceConfidence" in gi_source:
        raise SystemExit("ReSTIR GI must not fade accepted reservoir energy with uncorrected motion heuristics")
    if "vec3 selectedVisibility = srTransmittance(local + N * 0.02, visibilityEnd);" not in gi_source:
        raise SystemExit("ReSTIR GI must evaluate the selected path's visibility from the destination receiver")
    if "srTransmittance(o, hitPos)" in lighting_source or "srTransmittance(o, o + dir * maxDist)" in lighting_source:
        raise SystemExit("ReSTIR GI reservoirs must store outgoing radiance without source-receiver visibility baked in")
    if "srGiSoftClampW" in gi_source or "clamp(J, 0.1, 10.0)" in reservoir_source:
        raise SystemExit("ReSTIR GI must not hard-clamp reservoir weights or area Jacobians")
    if "float storedW = W;" not in gi_source:
        raise SystemExit("ReSTIR GI M-cap must preserve the normalized reservoir weight")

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

        for shader in PASSES:
            variants = [("", "")]
            if shader == "Softraced_atrous.comp":
                variants = [
                    ("", ""),
                    ("_final_second", "#define SR_ATROUS_FINAL_SECOND\n#define SR_ATROUS_RADIUS 2\n"),
                    ("_final", "#define SR_ATROUS_FINAL\n#define SR_ATROUS_RADIUS 4\n"),
                ]
            for suffix, defines in variants:
                wrapper = include_root / "program" / f"__ci_{shader}{suffix}"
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
                print(f"Compiling {shader}{suffix}", flush=True)
                subprocess.run(
                    [
                        compiler, "-G", "-S", "comp", f"-I{include_root}",
                        "--auto-map-bindings", "--auto-map-locations",
                        "-o", str(output), str(wrapper),
                    ],
                    check=True,
                    cwd=ROOT,
                )


if __name__ == "__main__":
    main()
