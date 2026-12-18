import json
import tempfile
import unittest
from pathlib import Path

from runtime_log_telemetry import parse_log, write_csv


SAMPLE = """[Render thread/INFO] [Softraced/gpu]: GPU pass RESTIR_GI over 120 samples: p50=800 us, p95=1200 us, p99=1400 us, mean=900 us, min=500 us, max=1600 us
[Render thread/INFO] [Softraced/upload]: Snapshot capture-to-render-upload latency over 120 uploads: p50=3 ms, p95=7 ms, p99=9 ms, avg=4 ms
[Render thread/INFO] [Softraced/upload]: Worker publish-to-render upload queue delay over 120 uploads: p50=200 us, p95=500 us, p99=800 us, avg=250 us
[Render thread/INFO] [Softraced/upload]: CPU buffer packing over 120 samples: p50=40 us, p95=70 us, p99=90 us, avg=45 us, avgBytes=4096, avgBuffers=2
[Render thread/INFO] [Softraced/upload]: GPU buffer upload submission over 120 samples: p50=60 us, p95=100 us, p99=120 us, avg=65 us, avgBytes=8192, avgBuffers=3
[Render thread/INFO] World scan over 120 ticks: loop p50/p95/p99=1/2/3 us avg=1 us; column-work p50/p95/p99=1/2/3 us avg=1 us; avgScannedColumns=2, avgVisitedColumns=2, avgBlocks=3, avgClassifyCacheMisses=1, pendingSnapshots=0, cpuQueueDepth=0; capacity lights=1/2 candidates=3 dropped(chunk/global/invalid/range)=0/0/0/0; palette=1/2 overflow=0; shapes=1/2 overflow=0; bricks=1/2 dropped=0; capture-work/tick p50/p95/p99=100/200/300 us avg=120 us; snapshot-process-work/tick p50/p95/p99=400/500/600 us avg=450 us; avgProcessedSnapshots=2.5, queueHighWaterMax=4
"""


class RuntimeLogTelemetryTests(unittest.TestCase):
    def read_sample(self):
        temp = tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False)
        with temp:
            temp.write(SAMPLE)
        path = Path(temp.name)
        self.addCleanup(path.unlink, missing_ok=True)
        return path

    def test_parses_all_cpu_and_gpu_window_types_without_unit_conflation(self):
        result = parse_log(self.read_sample())
        self.assertEqual(result["record_count"], 7)
        gpu = next(row for row in result["records"] if row["metric"] == "gpu_pass")
        self.assertEqual(gpu["pass"], "RESTIR_GI")
        self.assertEqual(gpu["unit"], "us")
        self.assertEqual(gpu["p95"], 1200.0)
        end_to_end = next(row for row in result["records"]
                          if row["metric"] == "snapshot_capture_to_upload")
        self.assertEqual(end_to_end["unit"], "ms")
        self.assertEqual(end_to_end["p99"], 9.0)

    def test_scan_window_exports_both_work_stages_and_queue_context(self):
        result = parse_log(self.read_sample())
        capture = next(row for row in result["records"]
                       if row["metric"] == "snapshot_capture_work_per_tick")
        processing = next(row for row in result["records"]
                          if row["metric"] == "snapshot_processing_work_per_tick")
        self.assertEqual(capture["p95"], 200.0)
        self.assertEqual(processing["mean"], 450.0)
        self.assertEqual(processing["avg_processed_snapshots"], 2.5)
        self.assertEqual(processing["queue_high_water_max"], 4)

    def test_unrelated_lines_and_empty_logs_do_not_create_fake_samples(self):
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False) as temp:
            temp.write("Minecraft started\nNo profiler output\n")
        path = Path(temp.name)
        self.addCleanup(path.unlink, missing_ok=True)
        result = parse_log(path)
        self.assertEqual(result["records"], [])
        self.assertEqual(result["record_count"], 0)

    def test_csv_export_keeps_missing_fields_empty(self):
        result = parse_log(self.read_sample())
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False) as temp:
            path = Path(temp.name)
        self.addCleanup(path.unlink, missing_ok=True)
        write_csv(path, result["records"])
        content = path.read_text(encoding="utf-8")
        self.assertIn("gpu_pass", content)
        self.assertIn("snapshot_capture_to_upload", content)


if __name__ == "__main__":
    unittest.main()
