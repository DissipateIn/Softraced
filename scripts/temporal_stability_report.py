#!/usr/bin/env python3
"""Measure consecutive-frame image change in explicitly static-camera captures.

This is a diagnostic for static-scene temporal instability, not a general
flicker detector. Camera and scene must remain fixed for the entire sequence.
"""
from __future__ import annotations

import argparse
import json
import math
import statistics
import sys
from pathlib import Path

from image_quality_report import ImageError, read_png, summarize_frame_metric


def sequence_paths(directory: Path):
    if not directory.is_dir():
        raise ImageError(f"{directory}: expected a capture directory")
    paths = sorted(p for p in directory.glob("*.png") if p.is_file())
    if len(paths) < 2:
        raise ImageError(f"{directory}: at least two PNG frames are required")
    return paths


def temporal_rmse(previous, current):
    if len(previous) != len(current):
        raise ImageError("consecutive frames have different pixel counts")
    squared = 0.0
    for a, b in zip(previous, current):
        for channel in range(3):
            delta = a[channel] - b[channel]
            squared += delta * delta
    return math.sqrt(squared / (len(previous) * 3))


def analyze_sequence(directory: Path, background):
    paths = sequence_paths(directory)
    previous_name = None
    previous_pixels = None
    previous_size = None
    transitions = []
    for path in paths:
        width, height, pixels, _alpha = read_png(path, background)
        if previous_size is not None and (width, height) != previous_size:
            raise ImageError(
                f"{path.name}: dimensions {width}x{height} differ from "
                f"previous frame dimensions {previous_size[0]}x{previous_size[1]}"
            )
        if previous_pixels is not None:
            transitions.append({
                "from": previous_name,
                "to": path.name,
                "linear_rgb_rmse": temporal_rmse(previous_pixels, pixels),
            })
        previous_name = path.name
        previous_pixels = pixels
        previous_size = (width, height)
    values = [item["linear_rgb_rmse"] for item in transitions]
    return {
        "frames": len(paths),
        "transitions": len(transitions),
        "resolution": {"width": previous_size[0], "height": previous_size[1]},
        "temporal_linear_rgb_rmse": summarize_frame_metric(values),
        "transitions_detail": transitions,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path, help="baseline static-camera PNG sequence directory")
    parser.add_argument("candidate", type=Path, help="candidate static-camera PNG sequence directory")
    parser.add_argument("--camera-mode", choices=("static",), required=True,
                        help="must be 'static'; moving-camera compensation is not implemented")
    parser.add_argument("--background", nargs=3, type=float, default=(0.0, 0.0, 0.0),
                        metavar=("R", "G", "B"),
                        help="linear RGB alpha-composite background (default black)")
    parser.add_argument("--json-out", type=Path, help="optional JSON report path")
    args = parser.parse_args(argv)
    if any(value < 0 or value > 1 for value in args.background):
        parser.error("--background values must be between 0 and 1")
    try:
        baseline = analyze_sequence(args.baseline, tuple(args.background))
        candidate = analyze_sequence(args.candidate, tuple(args.background))
        baseline_names = [item["to"] for item in baseline["transitions_detail"]]
        candidate_names = [item["to"] for item in candidate["transitions_detail"]]
        if baseline_names != candidate_names:
            raise ImageError("baseline and candidate must contain identical ordered PNG filenames")
        if baseline["resolution"] != candidate["resolution"]:
            raise ImageError("baseline and candidate sequence resolutions differ")
        baseline_values = [item["linear_rgb_rmse"] for item in baseline["transitions_detail"]]
        candidate_values = [item["linear_rgb_rmse"] for item in candidate["transitions_detail"]]
        deltas = [new - old for old, new in zip(baseline_values, candidate_values)]
        report = {
            "method": "consecutive-frame linear-light RGB RMSE",
            "camera_mode": "static",
            "interpretation": (
                "Lower values mean less consecutive-frame image change only when "
                "the scene and camera are genuinely fixed. This metric cannot "
                "separate rendering flicker from animated content, particles, "
                "entities, weather, or other scene changes."
            ),
            "baseline": baseline,
            "candidate": candidate,
            "candidate_minus_baseline": summarize_frame_metric(deltas),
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
