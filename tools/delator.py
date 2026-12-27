"""Delator: says what a photo gives away, byte by byte. It shares no code with the app, so a mistake there doesn't hide here.

    python tools/delator.py show FILE...           everything the file says about where it comes from
    python tools/delator.py judge FILE...          compares copies with the real photos of the phone they claim to be

The real photos are those of tools/fetch_samples.py, in pruebas/fotos. Only the standard library.
"""
import collections, glob, math, os, struct, sys

REAL = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "pruebas", "fotos")
SIZES = {1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 6: 1, 7: 1, 8: 2, 9: 4, 10: 8, 11: 4, 12: 8}
NAMES = {0x100: "ImageWidth", 0x101: "ImageLength", 0x10E: "ImageDescription", 0x10F: "Make", 0x110: "Model", 0x112: "Orientation", 0x11A: "XResolution", 0x11B: "YResolution", 0x128: "ResolutionUnit",
         0x131: "Software", 0x132: "DateTime", 0x13B: "Artist", 0x213: "YCbCrPositioning", 0x8769: "Exif", 0x8825: "GPS", 0x829A: "ExposureTime", 0x829D: "FNumber", 0x8822: "ExposureProgram", 0x8827: "ISO",
         0x9000: "ExifVersion", 0x9003: "DateTimeOriginal", 0x9004: "DateTimeDigitized", 0x9010: "OffsetTime", 0x9011: "OffsetTimeOriginal", 0x9012: "OffsetTimeDigitized", 0x9101: "ComponentsConfiguration",
         0x9201: "ShutterSpeed", 0x9202: "Aperture", 0x9203: "Brightness", 0x9204: "ExposureBias", 0x9205: "MaxAperture", 0x9206: "SubjectDistance", 0x9207: "MeteringMode", 0x9208: "LightSource", 0x9209: "Flash",
         0x920A: "FocalLength", 0x927C: "MakerNote", 0x9286: "UserComment", 0x9290: "SubSecTime", 0x9291: "SubSecTimeOriginal", 0x9292: "SubSecTimeDigitized", 0xA000: "FlashpixVersion", 0xA001: "ColorSpace",
         0xA002: "PixelXDimension", 0xA003: "PixelYDimension", 0xA005: "Interop", 0xA217: "SensingMethod", 0xA301: "SceneType", 0xA401: "CustomRendered", 0xA402: "ExposureMode", 0xA403: "WhiteBalance", 0xA404: "DigitalZoom",
         0xA405: "FocalLength35", 0xA406: "SceneCaptureType", 0xA408: "Contrast", 0xA409: "Saturation", 0xA40A: "Sharpness", 0xA40C: "SubjectDistanceRange", 0xA420: "ImageUniqueID", 0xA432: "LensSpecification",
         0xA433: "LensMake", 0xA434: "LensModel", 0xA460: "CompositeImage"}

def tiff(t):
    """The directories of an EXIF block, in file order, with where each value sits."""
    e = {b"II": "<", b"MM": ">"}[t[:2]]
    out = {"order": t[:2].decode(), "ifds": {}}
    def read(name, at):
        if at in (0, None) or at + 2 > len(t): return None
        n = struct.unpack_from(e + "H", t, at)[0]; tags = []
        for i in range(n):
            tag, kind, count = struct.unpack_from(e + "HHI", t, at + 2 + 12 * i); size = SIZES.get(kind, 1) * count
            where = at + 10 + 12 * i if size <= 4 else struct.unpack_from(e + "I", t, at + 10 + 12 * i)[0]
            raw = t[where:where + size]
            if kind == 2: v = raw.split(b"\0")[0].decode("latin1")
            elif kind in (3, 4, 8, 9): v = list(struct.unpack(e + {3: "H", 4: "I", 8: "h", 9: "i"}[kind] * count, raw)) if len(raw) == size else None
            elif kind in (5, 10): v = [list(struct.unpack_from(e + ("II" if kind == 5 else "ii"), raw, 8 * k)) for k in range(count)] if len(raw) == size else None
            else: v = raw[:64].hex()
            if isinstance(v, list) and len(v) == 1: v = v[0]
            tags.append((tag, kind, count, v, where if size > 4 else None))
        out["ifds"][name] = tags
        for tag, kind, count, v, _ in tags:
            if name == "0" and tag == 0x8769: read("exif", v)
            if name == "0" and tag == 0x8825: read("gps", v)
            if name == "exif" and tag == 0xA005: read("interop", v)
        end = at + 2 + 12 * n
        return struct.unpack_from(e + "I", t, end)[0] if end + 4 <= len(t) else 0
    after = read("0", struct.unpack_from(e + "I", t, 4)[0])
    if after: read("1", after)
    return out

def jpeg(b):
    """Everything before the picture data, and what comes after the picture when the file is whole."""
    r = {"segments": [], "q": {}, "huffman": [], "exif": None}
    i = 2
    while i + 4 <= len(b):
        m = b[i + 1]; n = struct.unpack_from(">H", b, i + 2)[0]; d = b[i + 4:i + 2 + n]
        tag = f"{m:02X}"
        if m in range(0xE0, 0xF0):
            word = d[:4].decode("latin1"); word = "".join(c if c.isalnum() else "" for c in word); tag += ":" + (word if m in (0xE0, 0xE1, 0xE2) else "")
        r["segments"].append(tag)
        if m == 0xE1 and d[:6] == b"Exif\0\0" and r["exif"] is None: r["exif"] = d[6:]
        if m == 0xDB:
            j = 0
            while j + 65 <= len(d): r["q"][d[j] & 15] = list(d[j + 1:j + 65]); j += 65
        if m == 0xC4: r["huffman"].append(d.hex())
        if m in (0xC0, 0xC1, 0xC2): r["size"] = struct.unpack(">HH", d[1:5])[::-1]; r["sampling"] = [f"{d[7 + 3 * k]:02x}" for k in range(d[5])]; r["frame"] = m
        if m == 0xDD: r["restart"] = struct.unpack(">H", d)[0]
        i += 2 + n
        if m == 0xDA: break
    r["picture"] = i
    return r

STANDARD_HUFFMAN = None
def standard(h):
    """Whether the Huffman codes are the example ones of the standard, which cameras use and most apps don't."""
    all_ = b"".join(bytes.fromhex(x) for x in h)
    starts = [bytes([0x00]) + bytes([0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0]), bytes([0x10]) + bytes([0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7D]),
              bytes([0x01]) + bytes([0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0]), bytes([0x11]) + bytes([0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77])]
    return len(all_) == 416 and all(s in all_ for s in starts)

LUMA = [16, 11, 12, 14, 12, 10, 16, 14, 13, 14, 18, 17, 16, 19, 24, 40, 26, 24, 22, 22, 24, 49, 35, 37, 29, 40, 58, 51, 61, 60, 57, 51, 56, 55, 64, 72, 92, 78, 64, 68, 87, 69, 55, 56, 80, 109, 81, 87, 95, 98, 103, 104, 103, 62, 77, 113, 121, 112, 100, 120, 92, 101, 103, 99]
CHROMA = [17, 18, 18, 24, 21, 24, 47, 26, 26, 47, 99, 66, 56, 66] + [99] * 50
def quality(table, base):
    for q in range(1, 101):
        s = 5000 // q if q < 50 else 200 - 2 * q
        if [min(255, max(1, (v * s + 50) // 100)) for v in base] == table: return q
    return None

def describe(path):
    with open(path, "rb") as f: b = f.read()
    j = jpeg(b); d = {"segments": " ".join(j["segments"]), "size": list(j.get("size", ())), "sampling": " ".join(j.get("sampling", [])), "standard_huffman": standard(j["huffman"]), "restart": j.get("restart", 0),
                      "q": [j["q"].get(0), j["q"].get(1)], "quality": [quality(j["q"].get(0), LUMA), quality(j["q"].get(1), CHROMA)]}
    if j["exif"]:
        t = tiff(j["exif"]); d["order"] = t["order"]; d["tags"] = {k: [[NAMES.get(x[0], hex(x[0])) if k != "gps" else str(x[0]), x[1], x[2], x[3]] for x in v] for k, v in t["ifds"].items()}
        d["exif_size"] = len(j["exif"]); at = {x[0]: x[3] for x in t["ifds"].get("1", [])}
        small = j["exif"][at.get(0x201, 0):][:at.get(0x202, 0)]
        if small[:2] == b"\xff\xd8":
            k = jpeg(small); d["small"] = {"blocks": " ".join(k["segments"]), "sampling": " ".join(k.get("sampling", [])), "restart": marks(k), "long side": max(k.get("size", (0,)))}
    if path.endswith((".jpg", ".jpeg")):
        end = b.find(b"\xff\xd9", j["picture"]); d["after"] = len(b) - end - 2; d["bits_per_pixel"] = round(8 * (end - j["picture"]) / max(1, d["size"][0] * d["size"][1]), 2)
    return d

EDITORS = ("photoshop", "lightroom", "gimp", "paint", "photo editor", "heic", "snapseed", "google", "windows", "none")
def straight(d):
    """Whether a real photo comes straight from the camera: apps that save it again use the standard tables."""
    soft = str(value(d, "0", "Software") or "").lower()
    if not d.get("tags") or not d["standard_huffman"] or any(e in soft for e in EDITORS) and "hdr+" not in soft: return False
    # Xiaomi and OnePlus use the standard tables too, but they sign with no program and leave their own notes.
    own = str(value(d, "0", "Make")).lower() in ("xiaomi", "oneplus") and not soft and d["quality"][0] in (90, 95, 96)
    return own or d["quality"] == [None, None]

def value(d, ifd, name): return next((t[3] for t in d.get("tags", {}).get(ifd, []) if t[0] == name), None)
def marks(k):
    """Marks that split a picture in four, in the two ways seen, whatever its shape. Others, by how many squares apart they are."""
    n = k.get("restart", 0); squares = math.prod((v + 15) // 16 for v in k.get("size", (0,)))
    return "four parts" if n > 9 and n == -(-squares // 4) and squares % 4 == 0 else "four parts and one" if n > 9 and n == squares // 4 + 1 else n
def unit(v): return v[1] if isinstance(v, list) and len(v) == 2 and not isinstance(v[0], list) else v[-1][1] if isinstance(v, list) and v and isinstance(v[0], list) else None
# Fields whose unit is part of the value, such as 1/120 of a second.
CHANGE = {"Exif", "GPS", "Interop", "0x201", "0x202", "Orientation", "Artist", "ISO", "Software", "ImageWidth", "ImageLength", "PixelXDimension", "PixelYDimension", "OffsetTime", "OffsetTimeOriginal", "OffsetTimeDigitized"}
FREE = {"ExposureTime", "ShutterSpeed", "SubjectDistance"}

def judge(d, real, loose=()):
    """What gives a copy away next to real photos of the same phone. Private blocks of the maker can't be written honestly, so they are only counted. The values of [loose] fields aren't compared."""
    out = []; private = []
    order = lambda x: [m for m in x["segments"].split() if m[0] != "E"]
    if order(d) not in [order(r) for r in real]: out.append(f"block order {order(d)}, real {order(real[0])}")
    # What comes before the picture may lack a maker's private blocks, but the rest has to follow the same order.
    def inside(mine, theirs): rest = iter(theirs); return all(any(m == t for t in rest) for m in mine)
    if not any(inside(d["segments"].split(), r["segments"].split()) for r in real): out.append(f"blocks {d['segments']}, real {real[0]['segments']}")
    if not d["standard_huffman"]: out.append("Huffman codes made for this picture, as apps do")
    if d["q"] not in [r["q"] for r in real]: out.append(f"tables no photo of this phone has (quality {d['quality']})")
    if bool(d["restart"]) != any(r["restart"] for r in real): out.append(f"restart marks {d['restart']}")
    if d["sampling"] not in [r["sampling"] for r in real]: out.append(f"sampling {d['sampling']}")
    if sorted(d["size"]) not in [sorted(r["size"]) for r in real]: out.append(f"size {d['size']}")
    for m in {m for r in real for m in r["segments"].split() if m[0] == "E"} - set(d["segments"].split()):
        if all(m in r["segments"].split() for r in real): private.append(m)
    pictures = [r["small"] for r in real if "small" in r]
    for k, v in d.get("small", {}).items():
        if pictures and v not in [p[k] for p in pictures]: out.append(f"small picture: {k} {v}, real {pictures[0][k]}")
    for ifd in ("0", "exif", "gps", "interop", "1"):
        mine = {t[0]: t for t in d["tags"].get(ifd, [])}; theirs = [{t[0]: t for t in r["tags"].get(ifd, [])} for r in real if r["tags"].get(ifd)]
        if not theirs:
            if mine: out.append(f"[{ifd}] real photos don't have it")
            continue
        for n in mine:
            same = [t[n] for t in theirs if n in t]
            if not same: out.append(f"[{ifd}] {n} isn't in real ones"); continue
            if mine[n][1] not in [t[1] for t in same]: out.append(f"[{ifd}] {n} has type {mine[n][1]}, real {same[0][1]}")
            # A height of 0/0 is one the phone didn't know, not another unit.
            elif n not in FREE and (units := {unit(t[3]) for t in same} - {0}) and unit(mine[n][3]) not in units | {0}: out.append(f"[{ifd}] {n} counts in 1/{unit(mine[n][3])}, real 1/{unit(same[0][3])}")
            elif len({str(t[3]) for t in same}) == 1 and len(same) > 1 and str(same[0][3]) != str(mine[n][3]) and n not in CHANGE and n not in loose: out.append(f"[{ifd}] {n} is {mine[n][3]}, real {same[0][3]}")
        for n in set.intersection(*[set(t) for t in theirs]) - set(mine): out.append(f"[{ifd}] {n} is missing")
    return out, private

def samples():
    found = collections.defaultdict(list)
    for p in glob.glob(os.path.join(REAL, "*", "0*.*")):
        try: d = describe(p)
        except Exception as e: print("can't read", p, e); continue
        if straight(d): found[value(d, "0", "Model")].append(d)
    return found

def era(d):
    """Cameras change how they write now and then. Photos are only compared with those of the same time."""
    day = str(value(d, "exif", "DateTimeOriginal")); make = str(value(d, "0", "Make")).lower(); model = str(value(d, "0", "Model"))
    # One UI 6.1 changed the layout in the spring of 2024. Android 13 brought fractions of a second at the end of 2022.
    if make == "samsung": return 2 if value(d, "exif", "FlashpixVersion") is not None else int(day >= "2022:11:07")
    if make == "google": return 3 if "EB:" in d["segments"] else (day >= "2023:07:08") + (day >= "2023:10:20")
    return 0

def alike(d, known):
    """Real photos of this phone from the same time, or else of others of its maker."""
    model = str(value(d, "0", "Model")); make = str(value(d, "0", "Make")).lower(); now = era(d)
    same = [r for r in known.get({"CPH2449": "CPH2447"}.get(model, model), []) if era(r) == now]
    if same: return same, ""
    # SM-S901B is sold as SM-S901U in America.
    near = [r for m, some in known.items() if model.startswith("SM-") and m[:7] == model[:7] for r in some if era(r) == now]
    if near: return near, " (another version of it)"
    return [r for some in known.values() for r in some if str(value(r, "0", "Make")).lower() == make and era(r) == now], " (other phones of the maker)"

if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf8")
    if sys.argv[1] == "show":
        for p in sys.argv[2:]:
            d = describe(p); print("\n#", p)
            for k, v in d.items():
                if k == "tags":
                    for name, tags in v.items():
                        print(f"  [{name}]")
                        for t in tags: print("    ", *[str(x)[:70] for x in t])
                else: print(f"  {k}: {str(v)[:230]}")
    elif sys.argv[1] == "judge":
        known = samples(); print("real photos straight from the camera:", {k: len(v) for k, v in known.items()})
        for p in sys.argv[2:]:
            d = describe(p); model = value(d, "0", "Model"); print(f"\n# {os.path.basename(p)}: {model}")
            real, whose = alike(d, known)
            if not real: print("  no real photo to compare with"); continue
            out, private = judge(d, real); print(f"  next to {len(real)} real photos{whose}")
            for x in out: print("  -", x)
            if not out: print("  nothing gives it away in its format")
            if private: print("  not written on purpose:", " ".join(private))
