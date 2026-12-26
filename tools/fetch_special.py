"""Downloads freely usable HEIC, motion and HDR photos into pruebas/especiales, for SpecialPhotosTest. Nothing here is part of the app.

    python tools/fetch_special.py

They come from two public collections of test photos and from the samples of Google's HDR library and of libheif. The motion photo
and the HDR ones are some of those of tools/fetch_samples.py, whole.
"""
import os, urllib.parse as P, urllib.request as U

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(HERE, "pruebas", "especiales")
METADATA, EXIF = "drewnoakes/metadata-extractor-images/HEAD/", "ianare/exif-samples/HEAD/heic/"
FILES = {
    "m1034.heic": METADATA + "heic/IMG_1034.heic", "m2927.heic": METADATA + "heic/IMG_2927.HEIC", "m2928.heic": METADATA + "heic/IMG_2928.HEIC", "m2929.heic": METADATA + "heic/IMG_2929.HEIC",
    "m487.heic": METADATA + "heic/Issue 487.heic", "m263.heic": METADATA + "heic/Issue 263 dotnet.heic", "m437.heic": METADATA + "heic/Issue 437 (dotnet).heic", "mEof.heic": METADATA + "heic/exif-at-eof.heic",
    "sony.heic": METADATA + "heif/Sony ILCE-7M4 (A7M4).heif", "i5195.heic": EXIF + "IMG_5195.HEIC", "nokia.heic": EXIF + "mobile/HMD_Nokia_8.3_5G.heif", "nokiahdr.heic": EXIF + "mobile/HMD_Nokia_8.3_5G_hdr.heif",
    "ip13.heic": EXIF + "mobile/iphone_13_pro_max.HEIC", "ex.avif": "strukturag/libheif/HEAD/examples/example.avif", "ex.heic": "strukturag/libheif/HEAD/examples/example.heic",
    "uhdr.heic": "google/libultrahdr/HEAD/tests/data/gainmap_hevc_16x16.heic", "apple.jpg": "google/libultrahdr/HEAD/tests/data/apple_gainmap_new.jpg",
}

def save(name, url):
    path = os.path.join(OUT, name)
    if os.path.exists(path): return
    with U.urlopen(U.Request(url, headers={"User-Agent": "metadata-test-fetcher/1.0 (offline metadata tests)"}), timeout=60) as r: data = r.read()
    with open(path, "wb") as f: f.write(data)
    print(name, len(data))

if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for name, path in FILES.items(): save(name, "https://raw.githubusercontent.com/" + P.quote(path))
    for name, model, sample in (("mueve.jpg", "Pixel 8", "004"), ("luz-pixel8.jpg", "Pixel 8", "000"), ("luz-s24.jpg", "SM-S921B", "000"), ("luz-s24-2026.jpg", "SM-S921B", "002")):
        with open(os.path.join(HERE, "pruebas", "fotos", model, "fuentes.tsv"), encoding="utf8") as f:
            for line in f:
                if line.startswith(sample): save(name, line.rstrip("\n").split("\t")[-1])
