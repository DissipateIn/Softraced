import csv
import tempfile
import unittest
from pathlib import Path

from gpu_capture_report import (CaptureError, analyze, analyze_gi_scales, analyze_spatial_neighbors,
                                 analyze_spatial_rounds, analyze_svgf_passes, load_capture, summarize)


FIELDS = [
    "variant", "frame_index", "gpu_frame_us", "cpu_frame_us",
    "scene_id", "camera_mode", "minecraft", "loader", "softraced_build",
    "shader_pack_build", "graphics_api", "renderer_backend", "gpu_vendor", "gpu_model", "driver", "resolution",
    "gi_render_scale", "active_light_count", "direct_candidate_count",
    "capture_tool", "restir_gi_us", "svgf_passes", "restir_spatial_neighbors", "restir_spatial_rounds",
]


def row(variant, frame, gpu, scale="100", svgf_passes="3", spatial_neighbors="2", spatial_rounds="1"):
    return {
        "variant": variant, "frame_index": str(frame),
        "gpu_frame_us": str(gpu), "cpu_frame_us": "5000",
        "scene_id": "test-scene", "camera_mode": "static",
        "minecraft": "1.21.11", "loader": "Fabric",
        "softraced_build": "test-commit", "shader_pack_build": "test-pack",
        "graphics_api": "OpenGL", "renderer_backend": "Desktop OpenGL",
        "gpu_vendor": "Test Vendor", "gpu_model": "Test GPU", "driver": "test-driver",
        "resolution": "1920x1080", "gi_render_scale": scale,
        "active_light_count": "64", "direct_candidate_count": "4",
        "capture_tool": "synthetic-test", "restir_gi_us": "1200",
        "svgf_passes": svgf_passes, "restir_spatial_neighbors": spatial_neighbors,
        "restir_spatial_rounds": spatial_rounds,
    }


class CaptureReportTests(unittest.TestCase):
    def write_csv(self, rows):
        temp = tempfile.NamedTemporaryFile("w", newline="", encoding="utf-8", delete=False)
        with temp:
            writer = csv.DictWriter(temp, fieldnames=FIELDS)
            writer.writeheader()
            writer.writerows(rows)
        self.addCleanup(Path(temp.name).unlink, missing_ok=True)
        return Path(temp.name)

    def test_summarize_uses_nearest_rank(self):
        result = summarize([1.0, 2.0, 3.0, 4.0])
        self.assertEqual(result["p50"], 2.0)
        self.assertEqual(result["p95"], 4.0)
        self.assertEqual(result["p99"], 4.0)

    def test_matched_variants_compare_and_summarize(self):
        path = self.write_csv([
            row("A", 1, 10), row("A", 2, 20),
            row("B", 1, 8), row("B", 2, 16),
        ])
        groups, metadata = load_capture(path)
        result = analyze(groups, metadata)
        self.assertEqual(result["A"]["metrics"]["gpu_frame_us"]["p95"], 20.0)
        self.assertEqual(result["B"]["metrics"]["restir_gi_us"]["samples"], 2)
        paired = result["B"]["paired_vs_baseline"]["gpu_frame_us"]
        self.assertEqual(paired["delta_us"]["mean"], -3.0)
        self.assertEqual(paired["percent_delta"]["mean"], -20.0)

    def test_frame_index_set_mismatch_is_rejected(self):
        path = self.write_csv([
            row("A", 1, 10), row("A", 2, 20),
            row("B", 1, 8), row("B", 3, 16),
        ])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "frame-index set"):
            analyze(groups, metadata)

    def test_metadata_mismatch_is_rejected_by_default(self):
        path = self.write_csv([
            row("A", 1, 10, "100"), row("B", 1, 9, "75"),
        ])
        groups, metadata = load_capture(path)
        with self.assertRaises(CaptureError):
            analyze(groups, metadata)

    def test_intentional_scale_mismatch_can_be_allowed(self):
        path = self.write_csv([
            row("A", 1, 10, "100"), row("B", 1, 9, "75"),
        ])
        groups, metadata = load_capture(path)
        result = analyze(groups, metadata, ["gi_render_scale"])
        self.assertEqual(set(result), {"A", "B"})

    def test_gpu_identity_mismatch_is_rejected_by_default(self):
        baseline = row("A", 1, 10)
        candidate = row("B", 1, 9)
        candidate["gpu_model"] = "Different GPU"
        path = self.write_csv([baseline, candidate])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "gpu_model"):
            analyze(groups, metadata)

    def test_intentional_gpu_identity_mismatch_can_be_allowed(self):
        baseline = row("A", 1, 10)
        candidate = row("B", 1, 9)
        candidate["gpu_vendor"] = "Different Vendor"
        candidate["gpu_model"] = "Different GPU"
        path = self.write_csv([baseline, candidate])
        groups, metadata = load_capture(path)
        result = analyze(groups, metadata, ["gpu_vendor", "gpu_model"])
        self.assertEqual(set(result), {"A", "B"})
        self.assertEqual(result["B"]["metadata"]["gpu_model"], "Different GPU")

    def test_renderer_and_api_are_independent_metadata(self):
        baseline = row("A", 1, 10)
        candidate = row("B", 1, 9)
        candidate["renderer_backend"] = "MobileGL"
        path = self.write_csv([baseline, candidate])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "renderer_backend"):
            analyze(groups, metadata)
        result = analyze(groups, metadata, ["renderer_backend"])
        self.assertEqual(result["B"]["metadata"]["graphics_api"], "OpenGL")

    def test_duplicate_frame_rejected(self):
        path = self.write_csv([row("A", 1, 10), row("A", 1, 11), row("B", 1, 9)])
        with self.assertRaisesRegex(CaptureError, "duplicate frame_index"):
            load_capture(path)

    def test_non_finite_duration_rejected(self):
        path = self.write_csv([row("A", 1, "nan"), row("B", 1, 9)])
        with self.assertRaisesRegex(CaptureError, "finite and non-negative"):
            load_capture(path)

    def test_gi_scale_comparison_requires_three_scales_and_uses_full_baseline(self):
        path = self.write_csv([
            row("half", 1, 7, "50"), row("full", 1, 10, "100"),
            row("three_quarter", 1, 8, "75"),
            row("half", 2, 8, "50"), row("full", 2, 12, "100"),
            row("three_quarter", 2, 9, "75"),
        ])
        groups, metadata = load_capture(path)
        result = analyze_gi_scales(groups, metadata)
        self.assertEqual(list(result)[0], "full")
        self.assertEqual(result["three_quarter"]["paired_vs_baseline"]["gpu_frame_us"]["percent_delta"]["mean"], -22.5)

    def test_gi_scale_comparison_rejects_missing_scale(self):
        path = self.write_csv([row("full", 1, 10, "100"), row("half", 1, 8, "50")])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "requires exactly one variant"):
            analyze_gi_scales(groups, metadata)

    def test_svgf_pass_comparison_uses_three_iteration_baseline(self):
        rows = []
        for passes in ("1", "2", "3", "4", "5"):
            rows.extend([row("svgf" + passes, 1, 10 + int(passes), svgf_passes=passes),
                         row("svgf" + passes, 2, 12 + int(passes), svgf_passes=passes)])
        path = self.write_csv(rows)
        groups, metadata = load_capture(path)
        result = analyze_svgf_passes(groups, metadata)
        self.assertEqual(list(result)[0], "svgf3")
        self.assertEqual(result["svgf3"]["paired_vs_baseline"], {})
        self.assertEqual(result["svgf5"]["paired_vs_baseline"]["gpu_frame_us"]["delta_us"]["mean"], 2.0)

    def test_svgf_pass_comparison_rejects_missing_or_duplicate_counts(self):
        path = self.write_csv([row("one", 1, 10, svgf_passes="1"), row("three", 1, 9, svgf_passes="3")])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "requires exactly one variant"):
            analyze_svgf_passes(groups, metadata)
        path = self.write_csv([row("one", 1, 10, svgf_passes="1"), row("one_b", 1, 9, svgf_passes="1")])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "multiple variants use"):
            analyze_svgf_passes(groups, metadata)

    def test_spatial_neighbor_comparison_requires_two_and_five(self):
        path = self.write_csv([
            row("mobile", 1, 10, spatial_neighbors="2"),
            row("photonics", 1, 8, spatial_neighbors="5"),
        ])
        groups, metadata = load_capture(path)
        result = analyze_spatial_neighbors(groups, metadata)
        self.assertEqual(list(result)[0], "mobile")
        self.assertEqual(result["photonics"]["paired_vs_baseline"]["gpu_frame_us"]["percent_delta"]["mean"], -20.0)

    def test_spatial_neighbor_comparison_rejects_other_setting_mismatches(self):
        a = row("mobile", 1, 10, spatial_neighbors="2")
        b = row("photonics", 1, 8, spatial_neighbors="5")
        b["active_light_count"] = "128"
        path = self.write_csv([a, b])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "active_light_count"):
            analyze_spatial_neighbors(groups, metadata)

    def test_spatial_round_comparison_uses_one_round_baseline(self):
        rows = []
        for rounds in ("1", "2", "3"):
            rows.extend([
                row("rounds" + rounds, 1, 100 + 10 * int(rounds), spatial_rounds=rounds),
                row("rounds" + rounds, 2, 120 + 10 * int(rounds), spatial_rounds=rounds),
            ])
        path = self.write_csv(rows)
        groups, metadata = load_capture(path)
        result = analyze_spatial_rounds(groups, metadata)
        self.assertEqual(list(result)[0], "rounds1")
        self.assertEqual(result["rounds1"]["paired_vs_baseline"], {})
        self.assertEqual(result["rounds3"]["paired_vs_baseline"]["gpu_frame_us"]["delta_us"]["mean"], 20.0)

    def test_spatial_round_comparison_rejects_missing_or_duplicate_counts(self):
        path = self.write_csv([
            row("one", 1, 10, spatial_rounds="1"),
            row("three", 1, 9, spatial_rounds="3"),
        ])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "requires exactly one variant"):
            analyze_spatial_rounds(groups, metadata)
        path = self.write_csv([
            row("one", 1, 10, spatial_rounds="1"),
            row("one_b", 1, 9, spatial_rounds="1"),
        ])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "multiple variants use"):
            analyze_spatial_rounds(groups, metadata)

    def test_spatial_round_comparison_rejects_unmatched_candidate_budget(self):
        baseline = row("one", 1, 10, spatial_rounds="1")
        middle = row("two", 1, 11, spatial_rounds="2")
        candidate = row("three", 1, 9, spatial_rounds="3")
        candidate["direct_candidate_count"] = "32"
        path = self.write_csv([baseline, middle, candidate])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "direct_candidate_count"):
            analyze_spatial_rounds(groups, metadata)

    def test_gi_scale_comparison_rejects_duplicate_scale(self):
        path = self.write_csv([
            row("full", 1, 10, "100"), row("full2", 1, 9, "100"),
            row("three_quarter", 1, 8, "75"), row("half", 1, 7, "50"),
        ])
        groups, metadata = load_capture(path)
        with self.assertRaisesRegex(CaptureError, "multiple variants use"):
            analyze_gi_scales(groups, metadata)


if __name__ == "__main__":
    unittest.main()
