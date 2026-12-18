#!/usr/bin/env python3
"""Gate temporal image-change metrics using per-frame camera/scene metadata.

This does not motion-compensate images. It excludes transitions with camera or
scene-state changes so raw pixel differences are not mislabeled as flicker.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

from image_quality_report import ImageError, read_png, summarize_frame_metric
from temporal_stability_report import temporal_rmse


def _finite_vector(value, length, field):
    if not isinstance(value, list) or len(value) != length:
        raise ImageError(f"{field}: expected an array of {length} numbers")
    if any(not isinstance(v, (int, float)) or isinstance(v, bool) or not math.isfinite(v) for v in value):
        raise ImageError(f"{field}: values must be finite numbers")
    return tuple(float(v) for v in value)


def load_manifest(path: Path):
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise ImageError(f"{path}: cannot read JSON manifest: {exc}") from exc
    if not isinstance(data, dict) or data.get("schema_version") != 1:
        raise ImageError(f"{path}: schema_version must be 1")
    capture_id = data.get("capture_id")
    if not isinstance(capture_id, str) or not capture_id.strip():
        raise ImageError(f"{path}: capture_id must be a non-empty string")
    frames = data.get("frames")
    if not isinstance(frames, list) or len(frames) < 2:
        raise ImageError(f"{path}: frames must contain at least two entries")
    parsed = []
    seen = set()
    for index, frame in enumerate(frames):
        label = f"{path}: frames[{index}]"
        if not isinstance(frame, dict):
            raise ImageError(f"{label}: expected an object")
        filename = frame.get("file")
        if not isinstance(filename, str) or not filename.lower().endswith(".png") or Path(filename).name != filename:
            raise ImageError(f"{label}.file: expected a PNG basename without directory components")
        if filename in seen:
            raise ImageError(f"{label}.file: duplicate filename {filename}")
        seen.add(filename)
        position = _finite_vector(frame.get("camera_position"), 3, f"{label}.camera_position")
        rotation = _finite_vector(frame.get("camera_rotation_xyzw"), 4, f"{label}.camera_rotation_xyzw")
        norm = math.sqrt(sum(v * v for v in rotation))
        if norm < 1e-8:
            raise ImageError(f"{label}.camera_rotation_xyzw: quaternion must be non-zero")
        rotation = tuple(v / norm for v in rotation)
        scene_state = frame.get("scene_state_id")
        if not isinstance(scene_state, str) or not scene_state.strip():
            raise ImageError(f"{label}.scene_state_id: expected a non-empty string")
        parsed.append({
            "file": filename,
            "camera_position": position,
            "camera_rotation_xyzw": rotation,
            "scene_state_id": scene_state,
        })
    return {"capture_id": capture_id, "frames": parsed}


def pose_delta(a, b):
    translation = math.sqrt(sum((x - y) ** 2 for x, y in zip(a["camera_position"], b["camera_position"])))
    qa, qb = a["camera_rotation_xyzw"], b["camera_rotation_xyzw"]
    dot = min(1.0, abs(sum(x * y for x, y in zip(qa, qb))))
    rotation_degrees = math.degrees(2.0 * math.acos(dot))
    return translation, rotation_degrees


def _read_sequence(directory, manifest, background):
    frames = []
    previous_size = None
    for metadata in manifest["frames"]:
        path = directory / metadata["file"]
        if not path.is_file():
            raise ImageError(f"{path}: frame listed in manifest is missing")
        width, height, pixels, _alpha = read_png(path, background)
        if previous_size is not None and (width, height) != previous_size:
            raise ImageError(f"{path}: frame dimensions differ within sequence")
        previous_size = (width, height)
        frames.append((metadata, pixels))
    return frames, previous_size


def analyze_pair(baseline_dir, candidate_dir, baseline_manifest_path, candidate_manifest_path,
                 background, translation_tolerance, rotation_tolerance):
    baseline_manifest = load_manifest(baseline_manifest_path)
    candidate_manifest = load_manifest(candidate_manifest_path)
    if baseline_manifest["capture_id"] != candidate_manifest["capture_id"]:
        raise ImageError("baseline and candidate capture_id values differ")
    left_meta, right_meta = baseline_manifest["frames"], candidate_manifest["frames"]
    if [f["file"] for f in left_meta] != [f["file"] for f in right_meta]:
        raise ImageError("baseline and candidate manifests must list identical ordered frame filenames")
    for index, (a, b) in enumerate(zip(left_meta, right_meta)):
        translation, rotation = pose_delta(a, b)
        if translation > translation_tolerance or rotation > rotation_tolerance:
            raise ImageError(
                f"frame {a['file']}: baseline/candidate camera poses differ "
                f"(translation {translation:.6g}, rotation {rotation:.6g} degrees)"
            )
        if a["scene_state_id"] != b["scene_state_id"]:
            raise ImageError(f"frame {a['file']}: baseline/candidate scene_state_id differs")
    baseline, baseline_size = _read_sequence(baseline_dir, baseline_manifest, background)
    candidate, candidate_size = _read_sequence(candidate_dir, candidate_manifest, background)
    if baseline_size != candidate_size:
        raise ImageError("baseline and candidate sequence resolutions differ")

    stationary = []
    moving = []
    baseline_values = []
    candidate_values = []
    delta_values = []
    for index in range(1, len(left_meta)):
        previous, current = left_meta[index - 1], left_meta[index]
        translation, rotation = pose_delta(previous, current)
        scene_changed = previous["scene_state_id"] != current["scene_state_id"]
        is_stationary = translation <= translation_tolerance and rotation <= rotation_tolerance and not scene_changed
        transition = {
            "from": previous["file"],
            "to": current["file"],
            "camera_translation": translation,
            "camera_rotation_degrees": rotation,
            "scene_state_changed": scene_changed,
        }
        if not is_stationary:
            transition["excluded_reason"] = "camera_motion" if (translation > translation_tolerance or rotation > rotation_tolerance) else "scene_state_change"
            moving.append(transition)
            continue
        left_rmse = temporal_rmse(baseline[index - 1][1], baseline[index][1])
        right_rmse = temporal_rmse(candidate[index - 1][1], candidate[index][1])
        transition["baseline_temporal_rmse"] = left_rmse
        transition["candidate_temporal_rmse"] = right_rmse
        transition["candidate_minus_baseline"] = right_rmse - left_rmse
        stationary.append(transition)
        baseline_values.append(left_rmse)
        candidate_values.append(right_rmse)
        delta_values.append(right_rmse - left_rmse)

    def summary(values):
        return summarize_frame_metric(values) if values else None

    return {
        "method": "metadata-gated consecutive-frame linear-light RGB RMSE",
        "motion_compensation": False,
        "capture_id": baseline_manifest["capture_id"],
        "camera_thresholds": {
            "translation_world_units": translation_tolerance,
            "rotation_degrees": rotation_tolerance,
        },
        "interpretation": (
            "Only transitions whose camera pose and scene_state_id remain within "
            "the supplied stationary thresholds are scored. Moving-camera and "
            "scene-changing transitions are excluded, not motion-compensated. "
            "scene_state_id must change whenever visible non-camera scene content changes."
        ),
        "frames": len(left_meta),
        "stationary_transitions": len(stationary),
        "excluded_transitions": len(moving),
        "baseline_stationary_temporal_rmse": summary(baseline_values),
        "candidate_stationary_temporal_rmse": summary(candidate_values),
        "candidate_minus_baseline": summary(delta_values),
        "stationary_transition_details": stationary,
        "excluded_transition_details": moving,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline_dir", type=Path)
    parser.add_argument("candidate_dir", type=Path)
    parser.add_argument("--baseline-manifest", type=Path, required=True)
    parser.add_argument("--candidate-manifest", type=Path, required=True)
    parser.add_argument("--translation-tolerance", type=float, default=1e-4)
    parser.add_argument("--rotation-tolerance-degrees", type=float, default=0.01)
    parser.add_argument("--background", nargs=3, type=float, default=(0.0, 0.0, 0.0), metavar=("R", "G", "B"))
    parser.add_argument("--json-out", type=Path)
    args = parser.parse_args(argv)
    if args.translation_tolerance < 0 or args.rotation_tolerance_degrees < 0:
        parser.error("camera tolerances must be non-negative")
    if any(value < 0 or value > 1 for value in args.background):
        parser.error("--background values must be between 0 and 1")
    try:
        report = analyze_pair(
            args.baseline_dir, args.candidate_dir, args.baseline_manifest,
            args.candidate_manifest, tuple(args.background),
            args.translation_tolerance, args.rotation_tolerance_degrees,
        )
    except (OSError, ImageError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    rendered = json.dumps(report, indent=2, allow_nan=False)
    print(rendered)
    if args.json_out:
        args.json_out.write_text(rendered + "\\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
