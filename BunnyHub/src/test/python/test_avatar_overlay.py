"""Run with a Pillow-enabled Python. No network or Discord credentials required."""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from PIL import Image, ImageDraw


class AvatarAnimationTest(unittest.TestCase):
    def test_large_static_preview(self):
        script = Path(__file__).resolve().parents[2] / "main/resources/avatar_overlay.py"
        with tempfile.TemporaryDirectory() as folder:
            work = Path(folder)
            Image.new("RGB", (2048, 2048), "blue").save(work / "base", "PNG")
            Image.new("RGBA", (288, 288)).save(work / "overlay", "PNG")
            subprocess.run([sys.executable, "-I", str(script), "2048"], cwd=work, check=True, timeout=15)
            with Image.open(work / "preview") as result:
                self.assertEqual((2048, 2048), result.size)
                self.assertEqual("PNG", result.format)

    def test_independent_gif_and_apng_motion(self):
        script = Path(__file__).resolve().parents[2] / "main/resources/avatar_overlay.py"
        with tempfile.TemporaryDirectory() as folder:
            work = Path(folder)
            red, blue = [Image.new("RGB", (128, 128), color) for color in ("red", "blue")]
            red.save(work / "base", "GIF", save_all=True, append_images=[blue], duration=140, loop=0)
            layers = []
            for x in (4, 112):
                im = Image.new("RGBA", (128, 128))
                ImageDraw.Draw(im).rectangle([x, 50, x + 9, 60], fill="lime")
                layers.append(im)
            layers[0].save(work / "overlay", "PNG", save_all=True, append_images=layers[1:], duration=210, loop=0)
            subprocess.run([sys.executable, "-I", str(script), "128"], cwd=work, check=True, timeout=15)
            with Image.open(work / "preview") as result:
                self.assertEqual("GIF", result.format)
                centers, edges = set(), set()
                for i in range(result.n_frames):
                    result.seek(i)
                    frame = result.convert("RGBA")
                    centers.add(frame.getpixel((64, 64)))
                    edges.add(frame.getpixel((6, 55))[3])
                    self.assertEqual(0, frame.getpixel((0, 0))[3])
                self.assertEqual(2, len(centers))
                self.assertEqual({0, 255}, edges)


if __name__ == "__main__":
    unittest.main()
