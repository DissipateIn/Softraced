import struct
import tempfile
import unittest
import zlib
from pathlib import Path

from image_quality_report import ImageError
from temporal_stability_report import analyze_sequence, temporal_rmse


def png_bytes(width, height, pixels):
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixels[y * width + x])
    def chunk(kind, payload):
        return (struct.pack(">I", len(payload)) + kind + payload
                + struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(bytes(raw))) + chunk(b"IEND", b""))


class TemporalStabilityTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)

    def write_frame(self, name, pixels):
        (self.directory / name).write_bytes(png_bytes(2, 2, pixels))

    def test_identical_static_frames_have_zero_temporal_change(self):
        pixels = [(30, 60, 90)] * 4
        self.write_frame("frame_0001.png", pixels)
        self.write_frame("frame_0002.png", pixels)
        report = analyze_sequence(self.directory, (0.0, 0.0, 0.0))
        self.assertEqual(report["transitions"], 1)
        self.assertEqual(report["temporal_linear_rgb_rmse"]["mean"], 0.0)

    def test_temporal_rmse_is_positive_for_changed_frames(self):
        dark = [(0, 0, 0)] * 4
        bright = [(255, 255, 255)] * 4
        self.assertGreater(temporal_rmse(dark, bright), 0.9)

    def test_single_frame_sequence_is_rejected(self):
        self.write_frame("frame_0001.png", [(0, 0, 0)] * 4)
        with self.assertRaisesRegex(ImageError, "at least two"):
            analyze_sequence(self.directory, (0.0, 0.0, 0.0))

    def test_resolution_change_is_rejected(self):
        self.write_frame("frame_0001.png", [(0, 0, 0)] * 4)
        raw = bytearray()
        for _ in range(3):
            raw.append(0)
            raw.extend((0, 0, 0))
        def chunk(kind, payload):
            return (struct.pack(">I", len(payload)) + kind + payload
                    + struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff))
        header = struct.pack(">IIBBBBB", 1, 3, 8, 2, 0, 0, 0)
        payload = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
                   + chunk(b"IDAT", zlib.compress(bytes(raw))) + chunk(b"IEND", b""))
        (self.directory / "frame_0002.png").write_bytes(payload)
        with self.assertRaisesRegex(ImageError, "dimensions"):
            analyze_sequence(self.directory, (0.0, 0.0, 0.0))


if __name__ == "__main__":
    unittest.main()
