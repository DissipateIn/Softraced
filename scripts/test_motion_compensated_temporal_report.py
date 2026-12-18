import io
import tempfile
import unittest
from pathlib import Path
from contextlib import redirect_stdout
from unittest.mock import patch

from motion_compensated_temporal_report import analyze_sequence, main, score_transition


class MotionCompensatedTemporalTests(unittest.TestCase):
    @staticmethod
    def texture(width, height):
        # Deterministic, non-periodic RGB texture with enough local structure
        # for block matching to recover a small integer translation.
        pixels = []
        for y in range(height):
            for x in range(width):
                v = (x * 37 + y * 61 + x * y * 13 + (x ^ (y * 3)) * 17) & 255
                pixels.append((v / 255.0, ((v * 3 + 29) & 255) / 255.0,
                               ((v * 7 + 11) & 255) / 255.0))
        return pixels

    @staticmethod
    def shift(pixels, width, height, dx, dy):
        out = [(0.0, 0.0, 0.0)] * (width * height)
        for y in range(height):
            for x in range(width):
                sx, sy = x - dx, y - dy
                if 0 <= sx < width and 0 <= sy < height:
                    out[y * width + x] = pixels[sy * width + sx]
        return out

    @staticmethod
    def rotate(pixels, width, height, degrees):
        # Nearest-neighbor inverse warp for a deterministic in-plane camera
        # rotation stress fixture. Black fill represents newly exposed pixels.
        import math

        angle = math.radians(degrees)
        cosine, sine = math.cos(angle), math.sin(angle)
        center_x, center_y = (width - 1) / 2, (height - 1) / 2
        output = []
        for y in range(height):
            for x in range(width):
                offset_x, offset_y = x - center_x, y - center_y
                source_x = round(cosine * offset_x + sine * offset_y + center_x)
                source_y = round(-sine * offset_x + cosine * offset_y + center_y)
                if 0 <= source_x < width and 0 <= source_y < height:
                    output.append(pixels[source_y * width + source_x])
                else:
                    output.append((0.0, 0.0, 0.0))
        return output

    def depth_parallax(self, width, height, boundary=28):
        # A static far plane shifts by one pixel while a nearer foreground
        # plane shifts by four pixels, producing two distinct motion fields.
        far = self.texture(width, height)
        near = [
            (
                ((x * 19 + y * 43 + x * y * 7) & 255) / 255.0,
                ((x * 53 + y * 11 + x * y * 3) & 255) / 255.0,
                ((x * 7 + y * 29 + x * y * 17) & 255) / 255.0,
            )
            for y in range(height) for x in range(width)
        ]
        previous = [
            near[y * width + x] if x >= boundary else far[y * width + x]
            for y in range(height) for x in range(width)
        ]
        current = []
        for y in range(height):
            for x in range(width):
                if x >= boundary + 4:
                    current.append(near[y * width + x - 4])
                else:
                    current.append(far[y * width + max(0, x - 1)])
        return previous, current

    def test_static_identical_frames_have_zero_residual(self):
        pixels = self.texture(32, 32)
        result = score_transition(pixels, pixels, 32, 32, block=8, radius=4)
        self.assertGreater(result["coverage"], 0.9)
        self.assertAlmostEqual(result["linear_rgb_rmse"], 0.0, places=12)

    def test_translation_is_compensated_for_valid_interior_blocks(self):
        width = height = 48
        previous = self.texture(width, height)
        current = self.shift(previous, width, height, 2, -1)
        result = score_transition(
            previous, current, width, height, block=8, radius=4,
            consistency_tolerance=1.0, max_match_error=0.001,
        )
        self.assertGreater(result["coverage"], 0.2)
        self.assertLess(result["linear_rgb_rmse"], 1e-8)
        motions = result["estimated_motion_blocks"]
        self.assertTrue(any(item["dx"] == 2 and item["dy"] == -1 for item in motions))

    def test_uncompensated_change_is_rejected_by_match_error_gate(self):
        width = height = 32
        previous = self.texture(width, height)
        current = [(1.0 - r, 1.0 - g, 1.0 - b) for r, g, b in previous]
        result = score_transition(
            previous, current, width, height, block=8, radius=2,
            consistency_tolerance=1.0, max_match_error=0.001,
        )
        self.assertEqual(result["valid_blocks"], 0)
        self.assertIsNone(result["linear_rgb_rmse"])
        self.assertGreater(sum(result["rejected_blocks"].values()), 0)

    def test_reverse_match_error_rejects_geometrically_consistent_false_match(self):
        pixels = [(0.2, 0.3, 0.4)] * 4
        # Forward displacement and reverse displacement cancel exactly, but
        # the reverse SAD is too high to trust this as a valid correspondence.
        with patch(
            "motion_compensated_temporal_report._best_match",
            side_effect=[(0.0, 0, 0, 1.0), (0.5, 0, 0, 1.0)],
        ):
            result = score_transition(
                pixels, pixels, 2, 2, block=2, radius=0,
                consistency_tolerance=0.0, max_match_error=0.1,
            )
        self.assertEqual(result["valid_blocks"], 0)
        self.assertEqual(result["rejected_blocks"]["reverse_match_error"], 1)
        self.assertIsNone(result["linear_rgb_rmse"])

    def test_forward_backward_inconsistency_rejects_occluded_correspondence(self):
        pixels = self.texture(2, 2)
        # A forward displacement with no cancelling reverse displacement is
        # an invalid correspondence, as expected at a disocclusion boundary.
        with patch(
            "motion_compensated_temporal_report._best_match",
            side_effect=[(0.0, 1, 0, 1.0), (0.0, 0, 0, 1.0)],
        ):
            result = score_transition(
                pixels, pixels, 2, 2, block=2, radius=1,
                consistency_tolerance=0.5, max_match_error=0.1,
            )
        self.assertEqual(result["valid_blocks"], 0)
        self.assertEqual(result["rejected_blocks"]["forward_backward"], 1)

    def test_local_animated_region_is_rejected_without_discarding_static_blocks(self):
        width = height = 32
        previous = self.texture(width, height)
        current = list(previous)
        for y in range(8, 16):
            for x in range(8, 16):
                index = y * width + x
                r, g, b = current[index]
                current[index] = (1.0 - r, 1.0 - g, 1.0 - b)
        result = score_transition(
            previous, current, width, height, block=8, radius=0,
            consistency_tolerance=0.0, max_match_error=0.001,
        )
        self.assertEqual(result["valid_blocks"], 15)
        self.assertEqual(result["rejected_blocks"]["match_error"], 1)
        self.assertAlmostEqual(result["coverage"], 15 / 16)

    def test_non_divisible_resolution_coverage_uses_full_image_area(self):
        width, height, block = 34, 33, 8
        pixels = self.texture(width, height)
        result = score_transition(pixels, pixels, width, height, block=block, radius=0)
        expected_valid_pixels = 4 * 4 * block * block
        self.assertEqual(result["valid_pixels"], expected_valid_pixels)
        self.assertAlmostEqual(
            result["coverage"], expected_valid_pixels / (width * height)
        )
        self.assertLess(result["coverage"], 1.0)


    def test_cli_passes_uniqueness_threshold_to_both_variants(self):
        sequence = {
            "frames": 2,
            "transitions": 1,
            "resolution": {"width": 8, "height": 8},
            "measured_transitions": 1,
            "scored_transitions": 1,
            "low_coverage_transitions": 0,
            "inconclusive_transitions": 0,
            "motion_compensated_linear_rgb_rmse": {"samples": 1},
            "valid_pixel_coverage": {"samples": 1},
            "transitions_detail": [{
                "from": "frame_0001.png",
                "to": "frame_0002.png",
                "coverage": 1.0,
                "linear_rgb_rmse": 0.0,
            }],
        }
        with tempfile.TemporaryDirectory() as baseline, tempfile.TemporaryDirectory() as candidate:
            with patch(
                "motion_compensated_temporal_report.analyze_sequence",
                return_value=sequence,
            ) as analyze, redirect_stdout(io.StringIO()):
                result = main([baseline, candidate, "--min-coverage", "0.5"])
        self.assertEqual(result, 0)
        self.assertEqual(analyze.call_count, 2)
        for call in analyze.call_args_list:
            self.assertEqual(call.args[-2], 0.001)
            self.assertEqual(call.args[-1], 0.5)

    def test_sequence_aggregate_excludes_low_coverage_transitions(self):
        from types import SimpleNamespace

        paths = [SimpleNamespace(name=f"frame_{index:04d}.png") for index in range(3)]
        scores = [
            {"linear_rgb_rmse": 0.1, "coverage": 0.75},
            {"linear_rgb_rmse": 0.9, "coverage": 0.125},
        ]
        with patch("motion_compensated_temporal_report.sequence_paths", return_value=paths):
            with patch("motion_compensated_temporal_report.read_png", return_value=(16, 16, [], None)):
                with patch("motion_compensated_temporal_report.score_transition", side_effect=scores):
                    report = analyze_sequence(
                        Path("capture"), (0.0, 0.0, 0.0), 8, 2, 1.5, 0.08, 0.001, 0.5
                    )

        self.assertEqual(report["measured_transitions"], 2)
        self.assertEqual(report["scored_transitions"], 1)
        self.assertEqual(report["low_coverage_transitions"], 1)
        self.assertEqual(report["inconclusive_transitions"], 1)
        self.assertEqual(report["motion_compensated_linear_rgb_rmse"]["samples"], 1)
        self.assertAlmostEqual(report["motion_compensated_linear_rgb_rmse"]["mean"], 0.1)
        self.assertEqual(report["valid_pixel_coverage"]["samples"], 2)

    def test_no_legal_match_returns_a_rejected_block_without_unpacking_error(self):
        pixels = self.texture(8, 8)
        with patch("motion_compensated_temporal_report._block_sad", return_value=float("inf")):
            result = score_transition(
                pixels, pixels, 8, 8, block=8, radius=1,
                consistency_tolerance=0.0, max_match_error=0.1,
            )
        self.assertEqual(result["valid_blocks"], 0)
        self.assertEqual(result["rejected_blocks"]["no_match"], 1)
        self.assertIsNone(result["linear_rgb_rmse"])

    def test_repeated_texture_is_rejected_as_ambiguous(self):
        width = height = 32
        tile = [
            ((x % 4) / 4.0, (y % 4) / 4.0, ((x + y) % 4) / 4.0)
            for y in range(4) for x in range(4)
        ]
        pixels = [
            tile[(y % 4) * 4 + (x % 4)]
            for y in range(height) for x in range(width)
        ]
        result = score_transition(
            pixels, pixels, width, height, block=8, radius=4,
            consistency_tolerance=0.0, max_match_error=0.001,
            min_match_uniqueness=0.001,
        )
        self.assertEqual(result["valid_blocks"], 0)
        self.assertGreater(result["rejected_blocks"]["ambiguous_match"], 0)
        self.assertIsNone(result["linear_rgb_rmse"])

    def test_camera_rotation_exposes_spatially_varying_block_motion(self):
        width = height = 64
        previous = self.texture(width, height)
        current = self.rotate(previous, width, height, 3.0)
        result = score_transition(
            previous, current, width, height, block=8, radius=8,
            consistency_tolerance=1.5, max_match_error=0.08,
        )
        vectors = {
            (item["dx"], item["dy"])
            for item in result["estimated_motion_blocks"]
        }
        # A camera rotation cannot be represented by one global translation.
        self.assertGreaterEqual(len(vectors), 3)
        self.assertGreater(result["coverage"], 0.25)
        self.assertLess(result["coverage"], 0.8)

    def test_depth_parallax_produces_distinct_near_and_far_motion(self):
        width, height = 64, 32
        previous, current = self.depth_parallax(width, height)
        result = score_transition(
            previous, current, width, height, block=8, radius=6,
            consistency_tolerance=1.5, max_match_error=0.08,
        )
        vectors = {
            (item["dx"], item["dy"])
            for item in result["estimated_motion_blocks"]
        }
        self.assertIn((1, 0), vectors)
        self.assertIn((4, 0), vectors)
        self.assertGreater(result["coverage"], 0.5)

    def test_motion_beyond_search_radius_fails_match_error_gate(self):
        width = height = 48
        previous = self.texture(width, height)
        current = self.shift(previous, width, height, 8, 0)
        result = score_transition(
            previous, current, width, height, block=8, radius=2,
            consistency_tolerance=1.0, max_match_error=0.001,
        )
        self.assertEqual(result["valid_blocks"], 0)
        self.assertIsNone(result["linear_rgb_rmse"])
        self.assertGreater(result["rejected_blocks"]["match_error"], 0)


if __name__ == "__main__":
    unittest.main()
