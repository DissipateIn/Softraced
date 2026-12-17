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
    if "if (!selectedIsFresh && length(selectedHitLocal - local) <= 5000.0)" not in gi_source:
        raise SystemExit("ReSTIR GI must skip the redundant visibility traversal for its fresh, already-traced sample")
    if "selectedVisibility = vec3(1.0);" not in gi_source:
        raise SystemExit("ReSTIR GI fresh-sample fallback must retain its already-validated visibility")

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
                variants = [("", ""), ("_final", "#define SR_ATROUS_FINAL\n#define SR_ATROUS_RADIUS 4\n")]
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
