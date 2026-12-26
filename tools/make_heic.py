"""Makes the small HEIC photos of the tests, one for each way a phone can be held: python tools/make_heic.py (needs pillow-heif).

Upright, every one shows the same: red, green, blue and yellow corners, from the top left on, clockwise.
"""
import os
from PIL import Image, ImageDraw
import pillow_heif

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "test", "resources", "heic")
# What a sensor sees when the picture has to be turned by each EXIF number to be upright.
BACK = {1: None, 2: Image.FLIP_LEFT_RIGHT, 3: Image.ROTATE_180, 4: Image.FLIP_TOP_BOTTOM, 5: Image.TRANSPOSE, 6: Image.ROTATE_90, 7: Image.TRANSVERSE, 8: Image.ROTATE_270}

upright = Image.new("RGB", (192, 256), "gray"); d = ImageDraw.Draw(upright)
for box, colour in (((0, 0, 95, 127), (220, 30, 30)), ((96, 0, 191, 127), (30, 180, 30)), ((96, 128, 191, 255), (30, 30, 220)), ((0, 128, 95, 255), (230, 220, 30))): d.rectangle(box, fill=colour)
os.makedirs(OUT, exist_ok=True)
for n, back in BACK.items():
    raw = upright.transpose(back) if back is not None else upright
    e = Image.Exif(); e[0x010F] = "samsung"; e[0x0110] = "SM-S911B"; e[0x0112] = n; e.get_ifd(0x8769)[0x9003] = "2024:05:01 10:20:30"
    path = os.path.join(OUT, f"turned{n}.heic")
    pillow_heif.from_pillow(raw).save(path, quality=60, exif=e.tobytes())
    print(n, raw.size, os.path.getsize(path))
# Recent Samsungs leave out the word "Exif" before the metadata.
with open(os.path.join(OUT, "turned6.heic"), "rb") as f: b = f.read()
assert b.count(b"\0\0\0\6Exif\0\0") == 1
with open(os.path.join(OUT, "wordless.heic"), "wb") as f: f.write(b.replace(b"\0\0\0\6Exif\0\0", b"\0\0\0\6\0\0\0\0\0\0"))
