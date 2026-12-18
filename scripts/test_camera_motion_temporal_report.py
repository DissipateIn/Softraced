import json
import struct
import tempfile
import unittest
import zlib
from pathlib import Path

from image_quality_report import ImageError
from camera_motion_temporal_report import analyze_pair, load_manifest, pose_delta


class CameraMotionManifestTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "capture.json"

    def write_manifest(self, frames):
        self.path.write_text(json.dumps({
            "schema_version": 1,
            "capture_id": "fixed-scene-run-01",
            "frames": frames,
        }), encoding="utf-8")

    @staticmethod
    def frame(name="frame_0001.png", position=None, rotation=None, scene="scene-a"):
        return {
            "file": name,
            "camera_position": position or [0, 0, 0],
            "camera_rotation_xyzw": rotation or [0, 0, 0, 1],
            "scene_state_id": scene,
        }

    @staticmethod
    def png_bytes(rgb):
        raw = b"".join(b"\x00" + bytes(rgb) * 2 for _ in range(2))

        def chunk(kind, payload):
            return (struct.pack(">I", len(payload)) + kind + payload
                    + struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff))

        header = struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0)
        return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
                + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))

    def write_pair_manifests(self, baseline_frames, candidate_frames):
        baseline_manifest = Path(self.temp.name) / "baseline.json"
        candidate_manifest = Path(self.temp.name) / "candidate.json"
        for path, entries in ((baseline_manifest, baseline_frames),
                              (candidate_manifest, candidate_frames)):
            path.write_text(json.dumps({
                "schema_version": 1,
                "capture_id": "same-path",
                "frames": entries,
            }), encoding="utf-8")
        return baseline_manifest, candidate_manifest

    def test_loads_and_normalizes_quaternion(self):
        self.write_manifest([
            self.frame(rotation=[0, 0, 0, 2]),
            self.frame("frame_0002.png"),
        ])
        manifest = load_manifest(self.path)
        self.assertEqual(manifest["frames"][0]["camera_rotation_xyzw"], (0, 0, 0, 1))

    def test_rejects_duplicate_filenames(self):
        self.write_manifest([self.frame(), self.frame()])
        with self.assertRaisesRegex(ImageError, "duplicate"):
            load_manifest(self.path)

    def test_rejects_path_traversal(self):
        self.write_manifest([
            self.frame("../frame.png"),
            self.frame("frame_0002.png"),
        ])
        with self.assertRaisesRegex(ImageError, "basename"):
            load_manifest(self.path)

    def test_rejects_zero_quaternion(self):
        self.write_manifest([
            self.frame(rotation=[0, 0, 0, 0]),
            self.frame("frame_0002.png"),
        ])
        with self.assertRaisesRegex(ImageError, "non-zero"):
            load_manifest(self.path)

    def test_pose_delta_ignores_quaternion_sign(self):
        self.write_manifest([
            self.frame(),
            self.frame("frame_0002.png", rotation=[0, 0, 0, -1]),
        ])
        frames = load_manifest(self.path)["frames"]
        self.assertEqual(pose_delta(frames[0], frames[1]), (0.0, 0.0))

    def test_moving_transition_is_excluded_and_static_transition_is_scored(self):
        baseline_dir = Path(self.temp.name) / "baseline"
        candidate_dir = Path(self.temp.name) / "candidate"
        baseline_dir.mkdir()
        candidate_dir.mkdir()
        frames = [
            self.frame("frame_0001.png", position=[0, 0, 0]),
            self.frame("frame_0002.png", position=[1, 0, 0]),
            self.frame("frame_0003.png", position=[1, 0, 0]),
        ]
        baseline_manifest, candidate_manifest = self.write_pair_manifests(
            [dict(item) for item in frames],
            [dict(item) for item in frames],
        )
        for name, color in zip(
            ("frame_0001.png", "frame_0002.png", "frame_0003.png"),
            ((0, 0, 0), (255, 255, 255), (255, 255, 255)),
        ):
            (baseline_dir / name).write_bytes(self.png_bytes(color))
        for name, color in zip(
            ("frame_0001.png", "frame_0002.png", "frame_0003.png"),
            ((0, 0, 0), (255, 255, 255), (0, 0, 0)),
        ):
            (candidate_dir / name).write_bytes(self.png_bytes(color))

        report = analyze_pair(
            baseline_dir, candidate_dir, baseline_manifest, candidate_manifest,
            (0.0, 0.0, 0.0), 1e-4, 0.01,
        )
        self.assertEqual(report["stationary_transitions"], 1)
        self.assertEqual(report["excluded_transitions"], 1)
        self.assertEqual(
            report["excluded_transition_details"][0]["excluded_reason"],
            "camera_motion",
        )
        self.assertGreater(report["candidate_minus_baseline"]["mean"], 0.9)

    def test_rejects_baseline_candidate_camera_path_mismatch(self):
        baseline = self.frame("frame_0001.png")
        candidate = self.frame("frame_0001.png", position=[0.1, 0, 0])
        left, right = self.write_pair_manifests(
            [baseline, self.frame("frame_0002.png")],
            [candidate, self.frame("frame_0002.png")],
        )
        with self.assertRaisesRegex(ImageError, "camera poses differ"):
            analyze_pair(
                Path("unused"), Path("unused"), left, right,
                (0.0, 0.0, 0.0), 1e-4, 0.01,
            )


if __name__ == "__main__":
    unittest.main()
