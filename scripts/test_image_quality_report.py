import struct
import tempfile
import unittest
import zlib
from pathlib import Path

from image_quality_report import ImageError, compare_pixels, read_png, summarize_frame_metric


def png_bytes(width, height, pixels, color_type=2):
    channels = 3 if color_type == 2 else 4
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixels[y * width + x])
    def chunk(kind, payload):
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff)
    header = struct.pack(">IIBBBBB", width, height, 8, color_type, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(bytes(raw))) + chunk(b"IEND", b""))


class ImageQualityReportTests(unittest.TestCase):
    def test_frame_metric_percentiles_use_nearest_rank(self):
        result = summarize_frame_metric([4.0, 1.0, 3.0, 2.0])
        self.assertEqual(result["p50"], 2.0)
        self.assertEqual(result["p95"], 4.0)
        self.assertEqual(result["p99"], 4.0)
        self.assertEqual(result["mean"], 2.5)

    def test_empty_frame_metric_is_rejected(self):
        with self.assertRaisesRegex(ImageError, "empty frame metric"):
            summarize_frame_metric([])

    def write_png(self, payload):
        handle = tempfile.NamedTemporaryFile(delete=False, suffix=".png")
        handle.write(payload)
        handle.close()
        path = Path(handle.name)
        self.addCleanup(path.unlink, missing_ok=True)
        return path

    def test_identical_png_has_zero_error_and_perfect_ssim(self):
        pixels = [(10, 20, 30)] * 16
        path = self.write_png(png_bytes(4, 4, pixels))
        w, h, a, alpha = read_png(path)
        result = compare_pixels(w, h, a, a, alpha, alpha)
        self.assertEqual(result["linear_rgb_rmse"], 0.0)
        self.assertIsNone(result["linear_rgb_psnr_db"])
        self.assertAlmostEqual(result["luminance_ssim_8x8_mean"], 1.0)

    def test_different_images_have_positive_error(self):
        a_path = self.write_png(png_bytes(2, 2, [(0, 0, 0)] * 4))
        b_path = self.write_png(png_bytes(2, 2, [(255, 255, 255)] * 4))
        _, _, a, aa = read_png(a_path)
        _, _, b, ba = read_png(b_path)
        result = compare_pixels(2, 2, a, b, aa, ba)
        self.assertGreater(result["linear_rgb_rmse"], 0.9)
        self.assertLess(result["luminance_ssim_8x8_mean"], 1.0)

    def test_corrupt_crc_is_rejected(self):
        payload = bytearray(png_bytes(1, 1, [(0, 0, 0)]))
        payload[-5] ^= 0x01
        path = self.write_png(bytes(payload))
        with self.assertRaisesRegex(ImageError, "CRC mismatch"):
            read_png(path)

    def test_rgba_alpha_is_reported_and_composited(self):
        path = self.write_png(png_bytes(1, 1, [(255, 0, 0, 128)], color_type=6))
        w, h, pixels, alpha = read_png(path)
        self.assertEqual((w, h), (1, 1))
        self.assertAlmostEqual(alpha[0], 128 / 255)
        self.assertGreater(pixels[0][0], 0.49)
        self.assertEqual(pixels[0][1], 0.0)

    def test_unsupported_interlace_is_rejected(self):
        payload = bytearray(png_bytes(1, 1, [(0, 0, 0)]))
        payload[28] = 1
        payload[29:33] = struct.pack(">I", zlib.crc32(b"IHDR" + payload[16:29]) & 0xffffffff)
        path = self.write_png(bytes(payload))
        with self.assertRaisesRegex(ImageError, "non-interlaced"):
            read_png(path)


if __name__ == "__main__":
    unittest.main()
