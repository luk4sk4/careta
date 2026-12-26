"""Draws PDF pages for the tests: reads page numbers, answers with width, height, scale and ARGB pixels.

RENDER=android copies what PdfRenderer does on a phone: whole-number page sizes, a plain scale, letters smoothed for
LCD screens and no annotations. RENDER=android-annots is the same with annotations, as some newer versions draw them, and RENDER=android-old squeezes
pages into whole points first."""
import ctypes, os, struct, sys
import numpy as np
import pypdfium2 as P
import pypdfium2.raw as R
mode = os.environ.get("RENDER", "")
d = P.PdfDocument(sys.argv[1]); o = sys.stdout.buffer

def phone(p):
    w, h = map(int, p.get_size()); s = min(2.5, (6_000_000 / max(1, w * h)) ** .5); W, H = max(1, int(w * s)), max(1, int(h * s))
    x, y = (s * w / p.get_width(), s * h / p.get_height()) if mode.endswith("old") else (s, s)
    b = R.FPDFBitmap_CreateEx(W, H, R.FPDFBitmap_BGRA, None, 0); R.FPDFBitmap_FillRect(b, 0, 0, W, H, 0xFFFFFFFF)
    R.FPDF_RenderPageBitmapWithMatrix(b, p.raw, R.FS_MATRIX(x, 0, 0, y, 0, 0), R.FS_RECTF(0, 0, W, H), R.FPDF_LCD_TEXT | (R.FPDF_ANNOT if mode.endswith("annots") else 0))
    n = R.FPDFBitmap_GetStride(b) * H; a = np.ctypeslib.as_array(ctypes.cast(R.FPDFBitmap_GetBuffer(b), ctypes.POINTER(ctypes.c_uint8)), (n,)).reshape(H, W, 4)[:, :, 2::-1].copy()
    R.FPDFBitmap_Destroy(b); return a, s

def desk(p):
    w, h = p.get_size(); s = min(2.5, (6_000_000 / max(1, w * h)) ** .5)
    return np.asarray(p.render(scale=s, may_draw_forms=False, draw_annots=False).to_pil().convert("RGB")), s

for line in sys.stdin:
    a, s = (phone if mode else desk)(d[int(line)]); a = a.astype(">u4")
    o.write(struct.pack(">iif", a.shape[1], a.shape[0], s)); o.write((0xFF000000 | a[:, :, 0] << 16 | a[:, :, 1] << 8 | a[:, :, 2]).astype(">u4").tobytes()); o.flush()
