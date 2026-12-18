#!/usr/bin/env python3
"""Export Softraced rolling runtime telemetry from a Minecraft latest.log.

The exporter preserves reported windows and units. It does not synthesize
per-frame samples, GPU timings, or measurements for metrics absent from a log.
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sys
from pathlib import Path

NUMBER = r"(\d+(?:\.\d+)?)"
RECORD_PATTERNS = [
    ("gpu_pass", re.compile(
        rf"GPU pass (?P<pass>[A-Z_]+) over (?P<count>\d+) samples: "
        rf"p50=(?P<p50>{NUMBER}) us, p95=(?P<p95>{NUMBER}) us, "
        rf"p99=(?P<p99>{NUMBER}) us, mean=(?P<mean>{NUMBER}) us, "
        rf"min=(?P<min>{NUMBER}) us, max=(?P<max>{NUMBER}) us"
    )),
    ("snapshot_capture_to_upload", re.compile(
        rf"Snapshot capture-to-render-upload latency over (?P<count>\d+) uploads: "
        rf"p50=(?P<p50>{NUMBER}) ms, p95=(?P<p95>{NUMBER}) ms, "
        rf"p99=(?P<p99>{NUMBER}) ms, avg=(?P<mean>{NUMBER}) ms"
    )),
    ("worker_publish_to_upload_queue", re.compile(
        rf"Worker publish-to-render upload queue delay over (?P<count>\d+) uploads: "
        rf"p50=(?P<p50>{NUMBER}) us, p95=(?P<p95>{NUMBER}) us, "
        rf"p99=(?P<p99>{NUMBER}) us, avg=(?P<mean>{NUMBER}) us"
    )),
    ("cpu_buffer_packing", re.compile(
        rf"CPU buffer packing over (?P<count>\d+) samples: "
        rf"p50=(?P<p50>{NUMBER}) us, p95=(?P<p95>{NUMBER}) us, "
        rf"p99=(?P<p99>{NUMBER}) us, avg=(?P<mean>{NUMBER}) us, "
        rf"avgBytes=(?P<avg_bytes>\d+), avgBuffers=(?P<avg_buffers>\d+)"
    )),
    ("cpu_upload_submission", re.compile(
        rf"GPU buffer upload submission over (?P<count>\d+) samples: "
        rf"p50=(?P<p50>{NUMBER}) us, p95=(?P<p95>{NUMBER}) us, "
        rf"p99=(?P<p99>{NUMBER}) us, avg=(?P<mean>{NUMBER}) us, "
        rf"avgBytes=(?P<avg_bytes>\d+), avgBuffers=(?P<avg_buffers>\d+)"
    )),
]
SCAN = re.compile(
    rf"World scan over (?P<count>\d+) ticks:.*?"
    rf"capture-work/tick p50/p95/p99=(?P<c50>{NUMBER})/(?P<c95>{NUMBER})/(?P<c99>{NUMBER}) us avg=(?P<cmean>{NUMBER}) us; "
    rf"snapshot-process-work/tick p50/p95/p99=(?P<p50>{NUMBER})/(?P<p95>{NUMBER})/(?P<p99>{NUMBER}) us avg=(?P<pmean>{NUMBER}) us; "
    rf"avgProcessedSnapshots=(?P<processed>{NUMBER}), queueHighWaterMax=(?P<queue>\d+)"
)

CSV_FIELDS = (
    "line", "metric", "pass", "sample_count", "unit", "p50", "p95", "p99",
    "mean", "min", "max", "avg_bytes", "avg_buffers",
    "avg_processed_snapshots", "queue_high_water_max",
)


def parse_log(path: Path) -> dict:
    records = []
    with path.open("r", encoding="utf-8", errors="replace") as handle:
        for line_number, line in enumerate(handle, start=1):
            scan = SCAN.search(line)
            if scan:
                values = scan.groupdict()
                for metric, prefix in (("snapshot_capture_work_per_tick", "c"),
                                       ("snapshot_processing_work_per_tick", "p")):
                    records.append({
                        "line": line_number, "metric": metric,
                        "sample_count": int(values["count"]), "unit": "us",
                        "p50": float(values[prefix + "50"]),
                        "p95": float(values[prefix + "95"]),
                        "p99": float(values[prefix + "99"]),
                        "mean": float(values[prefix + "mean"]),
                        "avg_processed_snapshots": float(values["processed"]),
                        "queue_high_water_max": int(values["queue"]),
                    })
                continue

            for metric, pattern in RECORD_PATTERNS:
                match = pattern.search(line)
                if not match:
                    continue
                values = match.groupdict()
                unit = "ms" if " ms" in match.group(0) else "us"
                record = {
                    "line": line_number, "metric": metric,
                    "sample_count": int(values["count"]), "unit": unit,
                }
                if values.get("pass") is not None:\n                    record["pass"] = values["pass"]\n                for key in ("p50", "p95", "p99", "mean", "min", "max"):
                    if values.get(key) is not None:
                        record[key] = float(values[key])
                for source, target in (("avg_bytes", "avg_bytes"),
                                       ("avg_buffers", "avg_buffers")):
                    if values.get(source) is not None:
                        record[target] = int(values[source])
                records.append(record)
                break

    return {
        "schema_version": 1,
        "source": path.name,
        "records": records,
        "record_count": len(records),
        "metrics_found": sorted({record["metric"] for record in records}),
    }


def write_csv(path: Path, records: list[dict]) -> None:
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=CSV_FIELDS, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(records)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("latest_log", type=Path, help="Minecraft latest.log")
    parser.add_argument("--json-out", type=Path, help="write machine-readable JSON")
    parser.add_argument("--csv-out", type=Path, help="write one row per reported telemetry window")
    parser.add_argument("--fail-on-empty", action="store_true",
                        help="return exit code 2 if no recognized Softraced telemetry is present")
    args = parser.parse_args(argv)
    try:
        result = parse_log(args.latest_log)
        if args.json_out:
            args.json_out.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        if args.csv_out:
            write_csv(args.csv_out, result["records"])
    except OSError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    print(f"Parsed {result['record_count']} telemetry windows from {result['source']}.")
    for metric in result["metrics_found"]:
        count = sum(record["metric"] == metric for record in result["records"])
        print(f"  {metric}: {count} window(s)")
    if not result["records"]:
        print("No recognized telemetry found; this is not evidence of zero cost or zero GPU time.")
        return 2 if args.fail_on_empty else 0
    print("GPU pass records are completed GPU-query durations; CPU metrics remain CPU-side timings.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
