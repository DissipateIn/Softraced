#!/usr/bin/env python3
"""Summarize and compare matched Softraced GPU-capture CSV runs.

Input is one row per captured frame. See docs/GPU_PROFILING.md for the
required metadata and metric columns. This tool analyzes supplied measurements;
it does not generate GPU timings or infer missing pass durations.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import statistics
import sys
from collections import defaultdict
from pathlib import Path
from typing import Iterable

REQUIRED_COLUMNS = (
    "variant", "frame_index", "gpu_frame_us", "cpu_frame_us",
    "scene_id", "camera_mode", "minecraft", "loader", "softraced_build",
    "shader_pack_build", "graphics_api", "renderer_backend", "gpu_vendor", "gpu_model", "driver", "resolution",
    "gi_render_scale", "active_light_count", "direct_candidate_count",
    "capture_tool",
)
METRIC_COLUMNS = (
    "gpu_frame_us", "cpu_frame_us", "voxel_trace_us", "restir_direct_us",
    "restir_spatial_us", "restir_gi_us", "svgf_atrous_us",
)
OPTIONAL_SETTING_COLUMNS = ("svgf_passes", "restir_spatial_neighbors", "restir_spatial_rounds")
METADATA_COLUMNS = tuple(c for c in REQUIRED_COLUMNS if c not in {
    "variant", "frame_index", "gpu_frame_us", "cpu_frame_us"
}) + OPTIONAL_SETTING_COLUMNS


class CaptureError(ValueError):
    pass


def _number(value: str, column: str, row_number: int, *, optional: bool = False):
    if value is None or value.strip() == "":
        if optional:
            return None
        raise CaptureError(f"row {row_number}: {column} is required")
    try:
        result = float(value)
    except ValueError as exc:
        raise CaptureError(f"row {row_number}: {column} must be numeric, got {value!r}") from exc
    if not math.isfinite(result) or result < 0:
        raise CaptureError(f"row {row_number}: {column} must be finite and non-negative")
    return result


def load_capture(path: Path):
    groups = defaultdict(list)
    metadata_by_variant = {}
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames is None:
            raise CaptureError(f"{path}: missing CSV header")
        missing = [name for name in REQUIRED_COLUMNS if name not in reader.fieldnames]
        if missing:
            raise CaptureError(f"{path}: missing required columns: {', '.join(missing)}")
        metadata_columns = tuple(key for key in METADATA_COLUMNS if key in reader.fieldnames)
        seen_frames = defaultdict(set)
        for row_number, row in enumerate(reader, start=2):
            variant = (row.get("variant") or "").strip()
            if not variant:
                raise CaptureError(f"row {row_number}: variant is required")
            metadata = {key: (row.get(key) or "").strip() for key in metadata_columns}
            empty = [key for key, value in metadata.items() if not value]
            if empty:
                raise CaptureError(f"row {row_number}: metadata fields required: {', '.join(empty)}")
            prior = metadata_by_variant.setdefault(variant, metadata)
            if prior != metadata:
                changed = [key for key in METADATA_COLUMNS if prior[key] != metadata[key]]
                raise CaptureError(
                    f"row {row_number}: metadata changed within variant {variant!r}: {', '.join(changed)}"
                )
            raw_frame = (row.get("frame_index") or "").strip()
            try:
                frame_index = int(raw_frame)
            except ValueError as exc:
                raise CaptureError(f"row {row_number}: frame_index must be an integer") from exc
            if frame_index in seen_frames[variant]:
                raise CaptureError(f"row {row_number}: duplicate frame_index {frame_index} in {variant!r}")
            seen_frames[variant].add(frame_index)
            metrics = {
                name: _number(row.get(name, ""), name, row_number, optional=name not in {
                    "gpu_frame_us", "cpu_frame_us"
                })
                for name in METRIC_COLUMNS
            }
            groups[variant].append({"frame_index": frame_index, **metrics})
    if len(groups) < 2:
        raise CaptureError("at least two variants are required for a comparison")
    return groups, metadata_by_variant


def percentile(values: list[float], p: float) -> float:
    ordered = sorted(values)
    index = max(0, math.ceil(p * len(ordered)) - 1)
    return ordered[min(index, len(ordered) - 1)]


def summarize(values: Iterable[float]):
    samples = list(values)
    if not samples:
        return None
    return {
        "samples": len(samples),
        "p50": percentile(samples, 0.50),
        "p95": percentile(samples, 0.95),
        "p99": percentile(samples, 0.99),
        "mean": statistics.fmean(samples),
        "min": min(samples),
        "max": max(samples),
    }


def analyze(groups, metadata, allow_mismatch=(), baseline_variant=None):
    variants = sorted(groups)
    if baseline_variant is not None:
        if baseline_variant not in groups:
            raise CaptureError(f"unknown baseline variant: {baseline_variant!r}")
        variants = [baseline_variant] + [variant for variant in variants if variant != baseline_variant]
    baseline = variants[0]
    ignored = set(allow_mismatch)
    mismatches = {}
    for variant in variants[1:]:
        differences = {
            key: {baseline: metadata[baseline][key], variant: metadata[variant][key]}
            for key in metadata[baseline]
            if key not in ignored and metadata[baseline][key] != metadata[variant][key]
        }
        if differences:
            mismatches[variant] = differences
    if mismatches:
        details = "; ".join(
            f"{variant}: " + ", ".join(
                f"{key} ({pair[baseline]!r} != {pair[variant]!r})"
                for key, pair in differences.items()
            )
            for variant, differences in mismatches.items()
        )
        raise CaptureError(
            "A/B captures do not share identical test conditions. "
            "Use --allow-mismatch only for intentionally varied dimensions. " + details
        )

    frame_sets = {variant: {row["frame_index"] for row in groups[variant]} for variant in variants}
    baseline_frames = frame_sets[baseline]
    for variant in variants[1:]:
        if frame_sets[variant] != baseline_frames:
            missing = sorted(baseline_frames - frame_sets[variant])
            extra = sorted(frame_sets[variant] - baseline_frames)
            raise CaptureError(
                f"variant {variant!r} does not contain the baseline frame-index set; "
                f"missing={missing[:10]}, extra={extra[:10]}"
            )

    baseline_rows = {row["frame_index"]: row for row in groups[baseline]}
    paired = {}
    for variant in variants:
        if variant == baseline:
            paired[variant] = {}
            continue
        candidate_rows = {row["frame_index"]: row for row in groups[variant]}
        paired_metrics = {}
        for metric in METRIC_COLUMNS:
            deltas = []
            percent_deltas = []
            for frame_index in sorted(baseline_frames):
                base_value = baseline_rows[frame_index][metric]
                candidate_value = candidate_rows[frame_index][metric]
                if base_value is None or candidate_value is None:
                    continue
                delta = candidate_value - base_value
                deltas.append(delta)
                if base_value > 0:
                    percent_deltas.append(100.0 * delta / base_value)
            if deltas:
                paired_metrics[metric] = {
                    "delta_us": summarize(deltas),
                    "percent_delta": summarize(percent_deltas),
                }
        paired[variant] = paired_metrics

    results = {}
    for variant in variants:
        rows = groups[variant]
        metrics = {}
        for metric in METRIC_COLUMNS:
            stats = summarize(row[metric] for row in rows if row[metric] is not None)
            if stats is not None:
                metrics[metric] = stats
        results[variant] = {
            "frames": len(rows),
            "frame_index_min": min(row["frame_index"] for row in rows),
            "frame_index_max": max(row["frame_index"] for row in rows),
            "metrics": metrics,
            "paired_vs_baseline": paired[variant],
            "metadata": metadata[variant],
        }
    return results


def analyze_gi_scales(groups, metadata):
    """Compare exactly 100%, 75%, and 50% GI receiver scales against full resolution."""
    variants_by_scale = {}
    for variant, fields in metadata.items():
        scale = fields.get("gi_render_scale", "").strip()
        if scale not in {"100", "75", "50"}:
            raise CaptureError(
                f"variant {variant!r}: gi_render_scale must be 100, 75, or 50 for a GI-scale comparison"
            )
        if scale in variants_by_scale:
            raise CaptureError(f"multiple variants use gi_render_scale={scale}")
        variants_by_scale[scale] = variant
    required = {"100", "75", "50"}
    if set(variants_by_scale) != required:
        missing = sorted(required - set(variants_by_scale))
        extra = sorted(set(variants_by_scale) - required)
        raise CaptureError(
            f"GI-scale comparison requires exactly one variant at 100, 75, and 50; missing={missing}, extra={extra}"
        )
    return analyze(
        groups, metadata, allow_mismatch=("gi_render_scale",),
        baseline_variant=variants_by_scale["100"],
    )


def analyze_svgf_passes(groups, metadata):
    """Compare exactly one capture at each SVGF iteration count 1–5, using 3 as baseline."""
    return analyze_setting_variants(
        groups, metadata, "svgf_passes", {"1", "2", "3", "4", "5"}, "3"
    )


def analyze_spatial_neighbors(groups, metadata):
    """Compare two and five direct ReSTIR spatial neighbors, using two as baseline."""
    return analyze_setting_variants(
        groups, metadata, "restir_spatial_neighbors", {"2", "5"}, "2"
    )


def analyze_spatial_rounds(groups, metadata):
    """Compare one, two, and three sequential direct ReSTIR spatial rounds, using one as baseline."""
    return analyze_setting_variants(
        groups, metadata, "restir_spatial_rounds", {"1", "2", "3"}, "1"
    )


def analyze_setting_variants(groups, metadata, setting, expected_values, baseline_value):
    variants_by_value = {}
    for variant, fields in metadata.items():
        value = fields.get(setting)
        if value is None:
            raise CaptureError(f"variant {variant!r}: CSV must include {setting} for this comparison")
        if value not in expected_values:
            raise CaptureError(f"variant {variant!r}: {setting} must be one of {sorted(expected_values)}")
        if value in variants_by_value:
            raise CaptureError(f"multiple variants use {setting}={value}")
        variants_by_value[value] = variant
    if set(variants_by_value) != expected_values:
        missing = sorted(expected_values - set(variants_by_value))
        extra = sorted(set(variants_by_value) - expected_values)
        raise CaptureError(
            f"{setting} comparison requires exactly one variant per setting value; "
            f"missing={missing}, extra={extra}"
        )
    return analyze(
        groups, metadata, allow_mismatch=(setting,),
        baseline_variant=variants_by_value[baseline_value],
    )


def variants_baseline(results):
    return next(iter(results))


def render_text(results, min_frames):
    lines = [
        "Softraced GPU capture comparison",
        "All durations are microseconds; percentiles use nearest-rank selection.",
        "",
        f"{'Variant':<18} {'Frames':>8} {'GPU p50':>12} {'GPU p95':>12} {'GPU p99':>12} {'CPU p95':>12}",
        "-" * 78,
    ]
    for variant, result in results.items():
        gpu = result["metrics"]["gpu_frame_us"]
        cpu = result["metrics"]["cpu_frame_us"]
        lines.append(
            f"{variant:<18} {result['frames']:>8} {gpu['p50']:>12.2f} "
            f"{gpu['p95']:>12.2f} {gpu['p99']:>12.2f} {cpu['p95']:>12.2f}"
        )
        if result["frames"] < min_frames:
            lines.append(
                f"  WARNING: {variant} has {result['frames']} frames; "
                f"protocol target is at least {min_frames}."
            )
        if result["paired_vs_baseline"]:
            for metric in ("gpu_frame_us", "cpu_frame_us", "restir_gi_us"):
                paired_stats = result["paired_vs_baseline"].get(metric)
                if paired_stats and paired_stats["percent_delta"]:
                    delta = paired_stats["percent_delta"]["mean"]
                    lines.append(f"  paired {metric} mean delta: {delta:+.2f}% vs {variants_baseline(results)}")
        for metric, stats in result["metrics"].items():
            if metric in ("gpu_frame_us", "cpu_frame_us"):
                continue
            lines.append(
                f"  {metric}: n={stats['samples']} p50={stats['p50']:.2f} "
                f"p95={stats['p95']:.2f} p99={stats['p99']:.2f}"
            )
    lines.extend(("", "Metadata (first variant):"))
    for key, value in next(iter(results.values()))["metadata"].items():
        lines.append(f"  {key}: {value}")
    lines.append("")
    lines.append("No result is a performance win unless image/energy correctness is also checked.")
    return "\n".join(lines)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path, help="combined one-row-per-frame capture CSV")
    parser.add_argument("--compare-gi-scales", action="store_true",
                        help="require matched 100/75/50 GI-scale variants and use 100 as the baseline")
    parser.add_argument("--compare-svgf-passes", action="store_true",
                        help="require exactly one variant for each SVGF iteration count 1–5; use 3 as baseline")
    parser.add_argument("--compare-spatial-neighbors", action="store_true",
                        help="compare exactly 2 and 5 direct ReSTIR spatial neighbors; use 2 as baseline")
    parser.add_argument("--compare-spatial-rounds", action="store_true",
                        help="compare exactly 1, 2, and 3 sequential direct ReSTIR spatial rounds; use 1 as baseline")
    parser.add_argument("--min-frames", type=int, default=1200,
                        help="minimum frames expected per variant (default: 1200)")
    parser.add_argument("--allow-mismatch", nargs="*", default=[],
                        choices=METADATA_COLUMNS,
                        help="metadata fields intentionally different between variants")
    parser.add_argument("--json-out", type=Path,
                        help="optional path for machine-readable JSON results")
    args = parser.parse_args(argv)
    if args.min_frames < 1:
        parser.error("--min-frames must be positive")
    try:
        groups, metadata = load_capture(args.csv)
        specialized = [args.compare_gi_scales, args.compare_svgf_passes, args.compare_spatial_neighbors, args.compare_spatial_rounds]
        if sum(specialized) > 1:
            raise CaptureError("choose only one specialized comparison mode")
        if any(specialized) and args.allow_mismatch:
            raise CaptureError("specialized comparison modes automatically allow only their selected setting to differ")
        if args.compare_gi_scales:
            results = analyze_gi_scales(groups, metadata)
        elif args.compare_svgf_passes:
            results = analyze_svgf_passes(groups, metadata)
        elif args.compare_spatial_neighbors:
            results = analyze_spatial_neighbors(groups, metadata)
        elif args.compare_spatial_rounds:
            results = analyze_spatial_rounds(groups, metadata)
        else:
            results = analyze(groups, metadata, args.allow_mismatch)
    except (OSError, CaptureError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    print(render_text(results, args.min_frames))
    if args.json_out:
        args.json_out.write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
