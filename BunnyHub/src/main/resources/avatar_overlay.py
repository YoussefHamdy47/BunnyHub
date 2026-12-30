"""Composite a Discord avatar and its transparent decoration on a shared timeline."""
import math
import os
import sys
from PIL import Image, ImageDraw, ImageOps

if sys.platform == "linux":
    import resource
    resource.setrlimit(resource.RLIMIT_AS, (384 << 20, 384 << 20))
    resource.setrlimit(resource.RLIMIT_FSIZE, (9 << 20, 9 << 20))

Image.MAX_IMAGE_PIXELS = 2048 * 2048
base, overlay = Image.open("base"), Image.open("overlay")
animated = any(getattr(im, "is_animated", False) for im in (base, overlay))
# Keep long loops within the worker memory limit, especially when both tracks move.
requested = int(sys.argv[1])
frame_count = sum(min(im.n_frames, 150) for im in (base, overlay))
size = min(requested, (384 if frame_count > 140 else 512) if animated else 2048)
diameter = round(size / 1.2)
offset = (size - diameter) // 2
mask = Image.new("L", (diameter * 3,) * 2)
ImageDraw.Draw(mask).ellipse((0, 0, mask.width - 1, mask.height - 1), fill=255)
mask = mask.resize((diameter,) * 2, Image.Resampling.LANCZOS)


def prepare(image, avatar):
    rgba = image.convert("RGBA")
    if avatar:
        crop = ImageOps.fit(rgba, (diameter,) * 2, method=Image.Resampling.LANCZOS)
        frame = Image.new("RGBA", (size, size))
        frame.paste(crop, (offset, offset), mask)
    else:
        frame = rgba.resize((size, size), Image.Resampling.LANCZOS)
    return frame


# Commit a usable still before decoding the entire animation. Never publish a partial GIF.
if animated:
    for image in (base, overlay):
        image.seek(int(image.info.get("default_image", False)))
    Image.alpha_composite(prepare(base, True), prepare(overlay, False)).save("still", "PNG", compress_level=1)
    os.replace("still", "preview")


def frames(image, avatar):
    result, elapsed = [], 0
    for index in range(int(image.info.get("default_image", False)), min(image.n_frames, 300)):
        image.seek(index)
        duration = max(20, int(image.info.get("duration", 100) or 100))
        if elapsed >= 10000:
            break
        if result and elapsed < len(result) * 80:
            elapsed += duration
            continue
        frame = prepare(image, avatar)
        result.append((elapsed, frame))
        elapsed += duration
    return result, elapsed


def at(track, time):
    frames, period = track
    return next(frame for start, frame in reversed(frames) if start <= time % period)


a, b = frames(base, True), frames(overlay, False)
if not animated:
    still = Image.alpha_composite(at(a, 0), at(b, 0))
    # A noisy 2048px image can exceed the bot's upload budget.
    import io
    buffer = io.BytesIO()
    still.save(buffer, "PNG")
    if buffer.tell() > 8 << 20:
        still.resize((1024, 1024), Image.Resampling.LANCZOS).save("preview", "PNG")
    else:
        with open("preview", "wb") as output:
            output.write(buffer.getbuffer())
else:
    periods = [period for items, period in (a, b) if len(items) > 1]
    period = math.lcm(*periods) if periods else 100
    if period > 10000:
        period = min(max(periods), 10000)
    count = min(56, max(2, round(period / 80)))
    output = []
    for i in range(count):
        time = i * period // count
        frame = Image.alpha_composite(at(a, time), at(b, time))
        indexed = frame.convert("RGB").quantize(colors=255, method=Image.Quantize.FASTOCTREE)
        indexed.paste(255, mask=frame.getchannel("A").point(lambda x: 255 if x < 100 else 0))
        output.append(indexed)
    delays = [10 * (round((i + 1) * period / count / 10) - round(i * period / count / 10)) for i in range(count)]
    output[0].save("animation", "GIF", save_all=True, append_images=output[1:], duration=delays,
                   loop=0, disposal=2, transparency=255, optimize=False)
    if os.path.getsize("animation") <= 8 << 20:
        os.replace("animation", "preview")
