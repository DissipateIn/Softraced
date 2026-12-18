import json
import tempfile
import unittest
from pathlib import Path

from image_quality_report import ImageError
from camera_motion_temporal_report import load_manifest, pose_delta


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

    def test_loads_and_normalizes_quaternion(self):
        self.write_manifest([self.frame(rotation=[0, 0, 0, 2]), self.frame("frame_0002.png")])
        manifest = load_manifest(self.path)
        self.assertEqual(manifest["frames"][0]["camera_rotation_xyzw"], (0, 0, 0, 1))

    def test_rejects_duplicate_filenames(self):
        self.write_manifest([self.frame(), self.frame()])
        with self.assertRaisesRegex(ImageError, "duplicate"):
            load_manifest(self.path)

    def test_rejects_path_traversal(self):
        self.write_manifest([self.frame("../frame.png"), self.frame("frame_0002.png")])
        with self.assertRaisesRegex(ImageError, "basename"):
            load_manifest(self.path)

    def test_rejects_zero_quaternion(self):
        self.write_manifest([self.frame(rotation=[0, 0, 0, 0]), self.frame("frame_0002.png")])
        with self.assertRaisesRegex(ImageError, "non-zero"):
            load_manifest(self.path)

    def test_pose_delta_ignores_quaternion_sign(self):
        a = self.frame()
        b = self.frame(rotation=[0, 0, 0, -1])
        left = load_pose(a)
        right = load_pose(b)
        self.assertEqual(pose_delta(left, right), (0.0, 0.0))


def load_pose(frame):
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / "capture.json"
        path.write_text(json.dumps({
            "schema_version": 1, "capture_id": "x",
            "frames": [frame, dict(frame, file="frame_0002.png")],
        }), encoding="utf-8")
        return load_manifest(path)["frames"][0]


if __name__ == "__main__":
    unittest.main()
