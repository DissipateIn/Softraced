#!/usr/bin/env python3
"""Estimate block motion and measure motion-compensated temporal image change.

This is an offline diagnostic, not a substitute for renderer-side reprojection.
It uses deterministic block matching in linear-light luminance, forward/backward
consistency and match-error gates to reject likely occlusions and false matches.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

from image_quality_report import ImageError, read_png, summarize_frame_metric


def luminance(pixels):
    return [0.2126 * p[0] + 0.7152 * p[1] + 0.0722 * p[2] for p in pixels]


def _block_sad(source, target, width, height, x, y, dx, dy, block):
    total = 0.0
    count = 0
    for oy in range(block):
        sy = y + oy
        ty = sy + dy
        if sy < 0 or sy >= height or ty < 0 or ty >= height:
            return math.inf
        for ox in range(block):
            sx = x + ox
            tx = sx + dx
            if sx < 0 or sx >= width or tx < 0 or tx >= width:
                return math.inf
            total += abs(source[sy * width + sx] - target[ty * width + tx])
            count += 1
    return total / count if count else math.inf


def _best_match(source, target, width, height, x, y, block, radius):
    best = (math.inf, 0, 0, math.inf)
    # Stable tie-breaking: smallest displacement magnitude, then dy, then dx.
    candidates = []
    for dy in range(-radius, radius + 1):
        for dx in range(-radius, radius + 1):
            error = _block_sad(source, target, width, height, x, y, dx, dy, block)
            if math.isfinite(error):
                candidates.append((error, dx * dx + dy * dy, dy, dx))
    if not candidates:
        return best
    candidates.sort()
    error, _distance, dy, dx = candidates[0]
    # The gap to the second-best displacement detects repeated/flat textures:
    # a deterministic tie-break is not evidence that the chosen motion is real.
    uniqueness = candidates[1][0] - error if len(candidates) > 1 else math.inf
    return error, dx, dy, uniqueness


def _grid(width, height, block):
    for y in range(0, height - block + 1, block):
        for x in range(0, width - block + 1, block):
            yield x, y


def estimate_valid_blocks(previous, current, width, height, block, radius,
                          consistency_tolerance, max_match_error,
                          min_match_uniqueness):
    previous_luma = luminance(previous)
    current_luma = luminance(current)
    valid = []
    rejected = {
        "no_match": 0,
        "forward_backward": 0,
        "match_error": 0,
        "reverse_match_error": 0,
        "ambiguous_match": 0,
    }
    for x, y in _grid(width, height, block):
        error, dx, dy, uniqueness = _best_match(
            previous_luma, current_luma, width, height, x, y, block, radius
        )
        if not math.isfinite(error):
            rejected["no_match"] += 1
            continue
        if error > max_match_error:
            rejected["match_error"] += 1
            continue
        if uniqueness < min_match_uniqueness:
            rejected["ambiguous_match"] += 1
            continue
        reverse_error, reverse_dx, reverse_dy, reverse_uniqueness = _best_match(
            current_luma, previous_luma, width, height,
            x + dx, y + dy, block, radius
        )
        if not math.isfinite(reverse_error):
            rejected["no_match"] += 1
            continue
        if math.hypot(dx + reverse_dx, dy + reverse_dy) > consistency_tolerance:
            rejected["forward_backward"] += 1
            continue
        # A geometrically consistent reverse vector can still be a poor match
        # (for example, an occluded or repetitive-texture block). Gate its SAD
        # independently instead of accepting it merely because it is finite.
        if reverse_error > max_match_error:
            rejected["reverse_match_error"] += 1
            continue
        if reverse_uniqueness < min_match_uniqueness:
            rejected["ambiguous_match"] += 1
            continue
        valid.append((x, y, dx, dy, error))
    return valid, rejected


def score_transition(previous, current, width, height, block=8, radius=8,
                     consistency_tolerance=1.5, max_match_error=0.08,
                     min_match_uniqueness=0.001):
    matches, rejected = estimate_valid_blocks(
        previous, current, width, height, block, radius,
        consistency_tolerance, max_match_error, min_match_uniqueness
    )
    squared = 0.0
    absolute = 0.0
    pixel_count = 0
    for x, y, dx, dy, _error in matches:
        for oy in range(block):
            for ox in range(block):
                a = previous[(y + oy) * width + x + ox]
                b = current[(y + oy + dy) * width + x + ox + dx]
                for channel in range(3):
                    delta = a[channel] - b[channel]
                    squared += delta * delta
                    absolute += abs(delta)
                    pixel_count += 1
    total_pixels = width * height
    valid_pixels = len(matches) * block * block
    coverage = valid_pixels / total_pixels if total_pixels else 0.0
    return {
        "linear_rgb_rmse": math.sqrt(squared / pixel_count) if pixel_count else None,
        "linear_rgb_mae": absolute / pixel_count if pixel_count else None,
        "valid_blocks": len(matches),
        "valid_pixels": valid_pixels,
        "coverage": coverage,
        "rejected_blocks": rejected,
        "estimated_motion_blocks": [
            {"x": x, "y": y, "dx": dx, "dy": dy, "mean_luma_sad": error}
            for x, y, dx, dy, error in matches
        ],
    }


def sequence_paths(directory: Path):
    if not directory.is_dir():
        raise ImageError(f"{directory}: expected a capture directory")
    paths = sorted(p for p in directory.glob("*.png") if p.is_file())
    if len(paths) < 2:
        raise ImageError(f"{directory}: at least two PNG frames are required")
    return paths


def analyze_sequence(directory, background, block, radius, consistency, max_error,
                     min_uniqueness, min_coverage=0.25):
    paths = sequence_paths(directory)
    previous_name = None
    previous_pixels = None
    previous_size = None
    transitions = []
    for path in paths:
        width, height, pixels, _alpha = read_png(path, background)
        if width < block or height < block:
            raise ImageError(
                f"{path.name}: image {width}x{height} is smaller than block size {block}"
            )
        if previous_size is not None and (width, height) != previous_size:
            raise ImageError(f"{path.name}: dimensions changed within sequence")
        if previous_pixels is not None:
            score = score_transition(
                previous_pixels, pixels, width, height, block, radius,
                consistency, max_error, min_uniqueness
            )
            transitions.append({"from": previous_name, "to": path.name, **score})
        previous_name, previous_pixels, previous_size = path.name, pixels, (width, height)
    measured = [t["linear_rgb_rmse"] for t in transitions if t["linear_rgb_rmse"] is not None]
    scored = [
        t["linear_rgb_rmse"] for t in transitions
        if t["linear_rgb_rmse"] is not None and t["coverage"] >= min_coverage
    ]
    coverage = [t["coverage"] for t in transitions]
    low_coverage = sum(t["coverage"] < min_coverage for t in transitions)
    return {
        "frames": len(paths),
        "transitions": len(transitions),
        "resolution": {"width": previous_size[0], "height": previous_size[1]},
        "measured_transitions": len(measured),
        "scored_transitions": len(scored),
        "low_coverage_transitions": low_coverage,
        "inconclusive_transitions": len(transitions) - len(scored),
        "motion_compensated_linear_rgb_rmse": summarize_frame_metric(scored) if scored else None,
        "valid_pixel_coverage": summarize_frame_metric(coverage) if coverage else None,
        "transitions_detail": transitions,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path, help="baseline PNG sequence directory")
    parser.add_argument("candidate", type=Path, help="candidate PNG sequence directory")
    parser.add_argument("--background", nargs=3, type=float, default=(0.0, 0.0, 0.0),
                        metavar=("R", "G", "B"))
    parser.add_argument("--block-size", type=int, default=8)
    parser.add_argument("--search-radius", type=int, default=8)
    parser.add_argument("--consistency-tolerance", type=float, default=1.5)
    parser.add_argument("--max-match-error", type=float, default=0.08,
                        help="maximum mean linear-luminance SAD for accepting a block")
    parser.add_argument("--min-match-uniqueness", type=float, default=0.001,
                        help="minimum best-vs-second-best SAD gap; rejects ambiguous repeated/flat texture matches")
    parser.add_argument("--min-coverage", type=float, default=0.25,
                        help="minimum valid pixel coverage per transition (default 0.25)")
    parser.add_argument("--json-out", type=Path)
    args = parser.parse_args(argv)
    if args.block_size < 2 or args.search_radius < 0:
        parser.error("block size must be >=2 and search radius must be non-negative")
    if (args.consistency_tolerance < 0 or args.max_match_error < 0
            or args.min_match_uniqueness < 0):
        parser.error("consistency tolerance, max match error, and minimum match uniqueness must be non-negative")
    if not 0 <= args.min_coverage <= 1:
        parser.error("--min-coverage must be between 0 and 1")
    if any(v < 0 or v > 1 for v in args.background):
        parser.error("--background values must be between 0 and 1")
    try:
        baseline = analyze_sequence(
            args.baseline, tuple(args.background), args.block_size,
            args.search_radius, args.consistency_tolerance, args.max_match_error,
            args.min_match_uniqueness, args.min_coverage
        )
        candidate = analyze_sequence(
            args.candidate, tuple(args.background), args.block_size,
            args.search_radius, args.consistency_tolerance, args.max_match_error,
            args.min_match_uniqueness, args.min_coverage
        )
        left_names = [t["to"] for t in baseline["transitions_detail"]]
        right_names = [t["to"] for t in candidate["transitions_detail"]]
        if left_names != right_names:
            raise ImageError("baseline and candidate must contain identical ordered frame filenames")
        if baseline["resolution"] != candidate["resolution"]:
            raise ImageError("baseline and candidate resolutions differ")
        deltas = []
        for left, right in zip(baseline["transitions_detail"], candidate["transitions_detail"]):
            if left["coverage"] < args.min_coverage or right["coverage"] < args.min_coverage:
                continue
            if left["linear_rgb_rmse"] is None or right["linear_rgb_rmse"] is None:
                continue
            deltas.append(right["linear_rgb_rmse"] - left["linear_rgb_rmse"])
        report = {
            "method": "block-matched linear-light RGB residual with forward/backward consistency",
            "motion_compensation": "coarse block translation only; no subpixel flow or camera/depth reprojection",
            "parameters": {
                "block_size": args.block_size,
                "search_radius_pixels": args.search_radius,
                "forward_backward_consistency_pixels": args.consistency_tolerance,
                "max_mean_linear_luminance_sad": args.max_match_error,
                "minimum_best_vs_second_best_sad_gap": args.min_match_uniqueness,
                "minimum_coverage_for_aggregate_and_variant_delta": args.min_coverage,
            },
            "interpretation": (
                "Lower residual indicates greater frame-to-frame agreement after coarse block translation. "
                "Forward/backward-inconsistent blocks and high-error blocks in either matching direction are "
                "rejected, and ambiguous best/second-best matches are rejected. Low coverage means the result is inconclusive; this offline metric cannot distinguish "
                "all disocclusions, animated content, transparency changes, or complex/deforming motion."
            ),
            "baseline": baseline,
            "candidate": candidate,
            "candidate_minus_baseline_rmse": summarize_frame_metric(deltas) if deltas else None,
            "compared_transitions": len(deltas),
        }
    except (OSError, ImageError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    rendered = json.dumps(report, indent=2, allow_nan=False)
    print(rendered)
    if args.json_out:
        args.json_out.write_text(rendered + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
