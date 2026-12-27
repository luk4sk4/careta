"""Makes the small pictures that move of the tests, with secrets where apps leave them: python tools/make_moving.py (needs Pillow).

Each has six frames, a dot that goes from side to side, and there is one of each kind that stands still.
"""
import os, struct, zlib
from PIL import Image, ImageCms, ImageDraw
from PIL.PngImagePlugin import PngInfo

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "test", "resources", "moving")
SECRET = "Lucia Real"
XMP = f"<x:xmpmeta xmlns:x='adobe:ns:meta/'>{SECRET} xmp-edit-history</x:xmpmeta>".encode()

def frame(i):
    im = Image.new("RGBA", (120, 80), (0, 0, 0, 0)); d = ImageDraw.Draw(im)
    d.rectangle((0, 50, 119, 79), fill=(127, 169, 140, 255)); d.ellipse((5 + i * 15, 20, 35 + i * 15, 50), fill=(242, 101, 74, 255)); return im

os.makedirs(OUT, exist_ok=True)
frames = [frame(i) for i in range(6)]
at = lambda name: os.path.join(OUT, name)
exif = Image.Exif(); exif[0x010F] = "Google"; exif[0x0110] = "Pixel 7"; exif[0x013B] = SECRET
colours = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes()
rest = dict(save_all=True, append_images=frames[1:], duration=80, loop=0)

frames[0].save(at("dot.gif"), disposal=2, comment=f"Made by {SECRET}".encode(), **rest)
with open(at("dot.gif"), "rb") as f: b = f.read()
# How Photoshop leaves its notes, and something after the end.
note = b"\x21\xff\x0bXMP DataXMP" + b"".join(bytes([len(XMP[i:i + 255])]) + XMP[i:i + 255] for i in range(0, len(XMP), 255)) + b"\0"
i = b.index(b"\x21\xf9")
with open(at("dot.gif"), "wb") as f: f.write(b[:i] + note + b[i:] + b"motion-video-secret")

# In a WebP the metadata starts right away, without the word "Exif" that Pillow puts first.
frames[0].save(at("dot.webp"), exif=exif.tobytes()[6:], xmp=XMP, icc_profile=colours, lossless=True, **rest)
info = PngInfo(); info.add_text("Author", SECRET); info.add_itxt("XML:com.adobe.xmp", XMP.decode())
frames[0].save(at("dot.png"), pnginfo=info, exif=exif.tobytes(), icc_profile=colours, disposal=1, **rest)
# Pillow writes no time of the last change, but other programs do.
with open(at("dot.png"), "rb") as f: b = f.read()
def chunk(name, body): return struct.pack(">I", len(body)) + name + body + struct.pack(">I", zlib.crc32(name + body))
with open(at("dot.png"), "wb") as f: f.write(b[:33] + chunk(b"tIME", bytes([7, 234, 12, 24, 14, 32, 7])) + b[33:])

for kind in ("gif", "webp", "png"):
    frames[0].save(at("still." + kind))
    print(kind, os.path.getsize(at("dot." + kind)), Image.open(at("dot." + kind)).n_frames)
