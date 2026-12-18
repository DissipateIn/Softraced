#!/usr/bin/env python3
"""Compare paired PNG captures without third-party Python dependencies.

Metrics are computed on sRGB-decoded, linear-light RGB values. Alpha is
composited over the configured background (black by default). This is an
offline image comparison utility, not a substitute for scene/runtime review.
"""
from __future__ import annotations

import argparse
import json
import math
import statistics
import struct
import sys
import zlib
from pathlib import Path

PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
WINDOW = 8


class ImageError(ValueError):
    pass


def _paeth(a: int, b: int, c: int) -> int:
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    if pb <= pc:
        return b
    return c


def read_png(path: Path, background=(0.0, 0.0, 0.0)):
    data = path.read_bytes()
    if not data.startswith(PNG_SIGNATURE):
        raise ImageError(f"{path}: not a PNG file")
    offset = len(PNG_SIGNATURE)
    width = height = bit_depth = color_type = interlace = None
    compressed = bytearray()
    palette = transparency = None
    while offset < len(data):
        if offset + 12 > len(data):
            raise ImageError(f"{path}: truncated PNG chunk")
        length = struct.unpack(">I", data[offset:offset + 4])[0]
        kind = data[offset + 4:offset + 8]
        start, end = offset + 8, offset + 8 + length
        if end + 4 > len(data):
            raise ImageError(f"{path}: truncated {kind!r} chunk")
        payload = data[start:end]
        expected_crc = struct.unpack(">I", data[end:end + 4])[0]
        actual_crc = zlib.crc32(kind + payload) & 0xffffffff
        if actual_crc != expected_crc:
            raise ImageError(f"{path}: CRC mismatch in {kind.decode('ascii', 'replace')} chunk")
        if kind == b"IHDR":
            if length != 13 or width is not None:
                raise ImageError(f"{path}: invalid IHDR")
            width, height, bit_depth, color_type, compression, filtering, interlace = struct.unpack(">IIBBBBB", payload)
            if compression != 0 or filtering != 0:
                raise ImageError(f"{path}: unsupported PNG compression/filter method")
        elif kind == b"IDAT":
            compressed.extend(payload)
        elif kind == b"PLTE":
            palette = payload
        elif kind == b"tRNS":
            transparency = payload
        elif kind == b"IEND":
            break
        offset = end + 4
    if width is None or width < 1 or height < 1:
        raise ImageError(f"{path}: missing or invalid dimensions")
    if bit_depth != 8 or interlace != 0:
        raise ImageError(f"{path}: only non-interlaced 8-bit PNGs are supported")
    channels_by_type = {0: 1, 2: 3, 4: 2, 6: 4}
    if color_type not in channels_by_type:
        raise ImageError(f"{path}: unsupported PNG color type {color_type}; use RGB or RGBA screenshots")
    channels = channels_by_type[color_type]
    stride = width * channels
    try:
        raw = zlib.decompress(bytes(compressed))
    except zlib.error as exc:
        raise ImageError(f"{path}: invalid compressed image data: {exc}") from exc
    if len(raw) != height * (stride + 1):
        raise ImageError(f"{path}: decompressed data length does not match dimensions")
    rows = []
    previous = bytearray(stride)
    cursor = 0
    for _y in range(height):
        filter_type = raw[cursor]
        cursor += 1
        scan = bytearray(raw[cursor:cursor + stride])
        cursor += stride
        for i in range(stride):
            left = scan[i - channels] if i >= channels else 0
            up = previous[i]
            upper_left = previous[i - channels] if i >= channels else 0
            if filter_type == 1:
                predictor = left
            elif filter_type == 2:
                predictor = up
            elif filter_type == 3:
                predictor = (left + up) // 2
            elif filter_type == 4:
                predictor = _paeth(left, up, upper_left)
            elif filter_type == 0:
                predictor = 0
            else:
                raise ImageError(f"{path}: unsupported PNG filter {filter_type}")
            scan[i] = (scan[i] + predictor) & 0xff
        rows.append(scan)
        previous = scan

    def linear(value):
        value = value / 255.0
        return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4

    pixels = []
    alpha_values = []
    for row in rows:
        for x in range(width):
            base = x * channels
            if color_type == 0:
                rgb = [row[base]] * 3
                alpha = 255
            elif color_type == 2:
                rgb = row[base:base + 3]
                alpha = 255
            elif color_type == 4:
                rgb = [row[base]] * 3
                alpha = row[base + 1]
            else:
                rgb = row[base:base + 3]
                alpha = row[base + 3]
            a = alpha / 255.0
            alpha_values.append(a)
            pixels.append(tuple(linear(rgb[c]) * a + background[c] * (1.0 - a) for c in range(3)))
    return width, height, pixels, alpha_values


def _ssim_window(a, b):
    count = len(a)
    mean_a = sum(a) / count
    mean_b = sum(b) / count
    var_a = sum((v - mean_a) ** 2 for v in a) / count
    var_b = sum((v - mean_b) ** 2 for v in b) / count
    cov = sum((a[i] - mean_a) * (b[i] - mean_b) for i in range(count)) / count
    c1, c2 = 0.01 ** 2, 0.03 ** 2
    return ((2 * mean_a * mean_b + c1) * (2 * cov + c2)) / (
        (mean_a ** 2 + mean_b ** 2 + c1) * (var_a + var_b + c2)
    )


def compare_pixels(width, height, baseline, candidate, alpha_a, alpha_b):
    if len(baseline) != len(candidate):
        raise ImageError("pixel count mismatch")
    count = len(baseline)
    channel_squared = [0.0, 0.0, 0.0]
    absolute = [0.0, 0.0, 0.0]
    luminance_a, luminance_b = [], []
    for pa, pb in zip(baseline, candidate):
        for channel in range(3):
            delta = pa[channel] - pb[channel]
            channel_squared[channel] += delta * delta
            absolute[channel] += abs(delta)
        luminance_a.append(0.2126 * pa[0] + 0.7152 * pa[1] + 0.0722 * pa[2])
        luminance_b.append(0.2126 * pb[0] + 0.7152 * pb[1] + 0.0722 * pb[2])
    mse = sum(channel_squared) / (count * 3)
    rmse = math.sqrt(mse)
    psnr = math.inf if mse == 0 else 10.0 * math.log10(1.0 / mse)
    ssim_values = []
    for y in range(0, height, WINDOW):
        for x in range(0, width, WINDOW):
            aa, bb = [], []
            for yy in range(y, min(y + WINDOW, height)):
                start = yy * width + x
                end = yy * width + min(x + WINDOW, width)
                aa.extend(luminance_a[start:end])
                bb.extend(luminance_b[start:end])
            ssim_values.append(_ssim_window(aa, bb))
    alpha_mae = sum(abs(a - b) for a, b in zip(alpha_a, alpha_b)) / count
    return {
        "width": width, "height": height, "pixels": count,
        "linear_rgb_rmse": rmse,
        "linear_rgb_psnr_db": psnr if math.isfinite(psnr) else None,
        "linear_rgb_mae": sum(absolute) / (count * 3),
        "per_channel_linear_rmse": [math.sqrt(v / count) for v in channel_squared],
        "luminance_ssim_8x8_mean": statistics.fmean(ssim_values),
        "alpha_mae": alpha_mae,
    }


def paired_paths(baseline: Path, candidate: Path):
    if baseline.is_file() and candidate.is_file():
        return [(baseline.name, baseline, candidate)]
    if not baseline.is_dir() or not candidate.is_dir():
        raise ImageError("provide either two PNG files or two directories")
    left = {p.name: p for p in baseline.glob("*.png") if p.is_file()}
    right = {p.name: p for p in candidate.glob("*.png") if p.is_file()}
    if not left or not right:
        raise ImageError("both directories must contain PNG files")
    if left.keys() != right.keys():
        missing_right = sorted(left.keys() - right.keys())
        missing_left = sorted(right.keys() - left.keys())
        raise ImageError(f"capture filenames differ; missing in candidate={missing_right}, missing in baseline={missing_left}")
    return [(name, left[name], right[name]) for name in sorted(left)]


def summarize_frame_metric(values):
    samples = sorted(values)
    if not samples:
        raise ImageError("cannot summarize an empty frame metric")
    def nearest_rank(p):
        return samples[max(0, min(len(samples) - 1, math.ceil(p * len(samples)) - 1))]
    return {
        "samples": len(samples),
        "p50": nearest_rank(0.50),
        "p95": nearest_rank(0.95),
        "p99": nearest_rank(0.99),
        "mean": statistics.fmean(samples),
        "min": samples[0],
        "max": samples[-1],
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path, help="baseline PNG or directory of paired PNGs")
    parser.add_argument("candidate", type=Path, help="candidate PNG or directory of paired PNGs")
    parser.add_argument("--background", nargs=3, type=float, default=(0.0, 0.0, 0.0),
                        metavar=("R", "G", "B"), help="linear RGB alpha-composite background (default black)")
    parser.add_argument("--json-out", type=Path, help="optional JSON report path")
    args = parser.parse_args(argv)
    if any(v < 0 or v > 1 for v in args.background):
        parser.error("--background values must be between 0 and 1")
    try:
        pairs = paired_paths(args.baseline, args.candidate)
        frames = []
        for name, left, right in pairs:
            wa, ha, a, alpha_a = read_png(left, tuple(args.background))
            wb, hb, b, alpha_b = read_png(right, tuple(args.background))
            if (wa, ha) != (wb, hb):
                raise ImageError(f"{name}: dimensions differ: baseline {wa}x{ha}, candidate {wb}x{hb}")
            frames.append({"file": name, **compare_pixels(wa, ha, a, b, alpha_a, alpha_b)})
    except (OSError, ImageError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    rmse_values = [f["linear_rgb_rmse"] for f in frames]
    ssim_values = [f["luminance_ssim_8x8_mean"] for f in frames]
    report = {
        "method": "linear-light RGB; sRGB transfer decoded; 8x8 non-overlapping luminance SSIM",
        "paired_frames": len(frames),
        "aggregate": {
            "frame_linear_rgb_rmse": summarize_frame_metric(rmse_values),
            "frame_luminance_ssim_8x8": summarize_frame_metric(ssim_values),
        },
        "frames": frames,
        "limitations": [
            "Images must be pixel-aligned captures of the same camera path and frame indices.",
            "SSIM is a non-overlapping 8x8 luminance-window mean, not a perceptual certification.",
            "Alpha is composited over the selected linear-RGB background; default is black.",
            "Metrics do not measure temporal stability, energy conservation, or GPU performance.",
        ],
    }
    print(json.dumps(report, indent=2, allow_nan=False))
    if args.json_out:
        args.json_out.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
