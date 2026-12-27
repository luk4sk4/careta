"""The lab: how well do Careta's copies pass for real photos? From 0, always caught, to 100, no better than tossing a coin.

    python tools/lab.py collect        sums up the photos of tools/fetch_samples.py in lab/real.json, sources.tsv and months.tsv
    ./gradlew -p core-tests copies     makes copies with the app's code
    python tools/lab.py score          attacks them, says what gives them away and compares with lab/score.json
    python tools/lab.py score --save   the same, and keeps the score

The design, and why each rule is there, is in lab/LABORATORIO.md. Needs lab/requirements.txt.
"""
import collections, concurrent.futures, csv, datetime, glob, json, math, os, random, re, sys
import numpy as np
import delator

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LAB, COPIES = os.path.join(ROOT, "lab"), os.path.join(ROOT, "core-tests", "build", "copies")
PER_PERSON = 15          # one person's habits mustn't stand for a phone
PEOPLE, FILES = 6, 3     # with fewer than these the numbers or the layout of a phone aren't judged
DROP, DROP_ONE = 3, 15   # how far the score, or that of one phone, may fall before it's an error

# ---- Phones ----

def phones():
    """From the app's catalogue, so there is one list."""
    text = open(os.path.join(ROOT, "app/src/main/java/app/careta/core/Catalog.kt"), encoding="utf8").read(); found = {}
    for m in re.finditer(r'^ {8}Phone\("(\w+)", "([^"]+)", "(\w+)", "([^"]+)", ([\d.]+), (\d+), ([\d.]+), (\d+), (\d+),(.*(?:\n {12}.*)*)', text, re.M):
        key, _, make, model, focal, _, _, w, h, rest = m.groups()
        written = re.search(r'written = "([^"]+)"', rest); wide = re.search(r"wide = (\d+) to (\d+)", rest); w, h = int(w), int(h)
        found[written.group(1) if written else model] = dict(key=key, make=make, model=model, focal=float(focal), given="exact = false" not in rest,
                                                             sizes=[[w, h], [int(wide.group(1)), int(wide.group(2))] if wide else [w, w * 9 // 16 // 2 * 2]])
    assert len(found) > 10, "Catalog.kt is written in another way"
    return found

# ---- Values: the numbers a photo gives about how it was taken ----

ALIAS = {"ISO": "ISOSpeedRatings", "FocalLength35": "FocalLengthIn35mmFilm", "ExposureBias": "ExposureBiasValue", "ShutterSpeed": "ShutterSpeedValue", "Aperture": "ApertureValue",
         "Brightness": "BrightnessValue", "MaxAperture": "MaxApertureValue", "DigitalZoom": "DigitalZoomRatio"}
CODES = ["MeteringMode", "Flash", "WhiteBalance", "LightSource", "SceneCaptureType", "ExposureMode", "ExposureProgram", "SensingMethod", "SubjectDistanceRange", "Contrast", "Saturation",
         "Sharpness", "CustomRendered", "ColorSpace", "YCbCrPositioning", "ResolutionUnit", "FocalLengthIn35mmFilm", "Orientation"]
THIRDS = {25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200}
# Which clue each number belongs to, to say in words what gives a copy away.
CLUES = {
    "exposure": ["exposure", "exposure over", "exposure under", "exposure round"], "ISO": ["iso", "iso third", "iso tens"], "light": ["exposure", "iso", "brightness"],
    "sums that don't add up": ["brightness off", "shutter off", "bias"], "aperture": ["fnumber", "aperture"], "fraction of a second": ["subsec", "subsec digits", "subsec same"], "focus": ["distance", "SubjectDistanceRange"], "zoom": ["zoom", "zoom under"],
    "codes": [c for c in CODES if c not in ("SubjectDistanceRange", "Orientation")], "rotation": ["Orientation", "tall"], "dates": ["dates same"],
}
FEATURES = sorted({f for group in CLUES.values() for f in group})

def pair(v):
    m = re.fullmatch(r"(-?\d+)/(-?\d+)", str(v)); return (int(m.group(1)), int(m.group(2))) if m and int(m.group(2)) else None
def number(v): p = pair(v); return p[0] / p[1] if p else float(v) if re.fullmatch(r"-?\d+(\.\d+)?", str(v)) else math.nan

def features(e):
    """The numbers of one photo, from its fields by name. The same for real photos and copies."""
    f = {c: number(e.get(c)) for c in CODES}
    t, iso, bright = number(e.get("ExposureTime")), number(e.get("ISOSpeedRatings")), number(e.get("BrightnessValue")); over, under = pair(e.get("ExposureTime")) or (math.nan, math.nan)
    speed = number(e.get("ShutterSpeedValue")); apex = number(e.get("ApertureValue")); log = lambda v: math.log2(v) if v > 0 else math.nan
    f |= {"exposure": log(t), "exposure over": over, "exposure under": under, "exposure round": float(under % 10 == 0) if over == 1 else math.nan}
    f |= {"iso": log(iso), "iso third": float(iso in THIRDS), "iso tens": iso % 10, "brightness": bright}
    f |= {"brightness off": bright - (apex - log(t) - log(iso / 3.125)), "bias": number(e.get("ExposureBiasValue")), "aperture": apex, "fnumber": number(e.get("FNumber"))}
    # Samsung writes the time itself where others write its logarithm.
    f["shutter off"] = min((abs(speed - v) for v in (t, -log(t)) if v == v), default=math.nan) if speed == speed else math.nan
    parts = [str(e.get(k) or "").strip() for k in ("SubSecTime", "SubSecTimeOriginal", "SubSecTimeDigitized")]
    f |= {"subsec": number(parts[1][:3]), "subsec digits": len(parts[1]), "subsec same": float(len(set(parts)) == 1), "dates same": float(e.get("DateTime") == e.get("DateTimeOriginal"))}
    # Some phones turn a portrait photo themselves and some only note it.
    f["tall"] = float(number(e.get("ImageLength")) > number(e.get("ImageWidth"))) if number(e.get("ImageWidth")) > 0 else math.nan
    f |= {"distance": log(number(e.get("SubjectDistance"))), "zoom": number(e.get("DigitalZoomRatio")), "zoom under": (pair(e.get("DigitalZoomRatio")) or (0, math.nan))[1]}
    return [None if f[k] != f[k] else round(float(f[k]), 4) for k in FEATURES]

def fields(d):
    """What a file says, named and written as Commons does."""
    out = {}
    for t in d["tags"].get("0", []) + d["tags"].get("exif", []):
        v = t[3]; out[ALIAS.get(t[0], t[0])] = f"{v[0]}/{v[1]}" if isinstance(v, list) and len(v) == 2 and all(isinstance(x, int) for x in v) else v
    return out

# ---- Collecting real photos ----

EDITED = ("adobe", "gimp", "snapseed", "photo", "picasa", "lightroom", "paint", "windows", "capture", "darktable", "luminar")
def untouched(e, make):
    """Signed by the camera and by nobody else."""
    soft = str(e.get("Software") or "")
    return bool(e.get("Model") and pair(e.get("ExposureTime"))) and (bool(re.match(r"[A-Z]\d{3}\w{8,10}$", soft)) if make == "samsung" else soft.startswith("HDR+") if make == "Google" else not soft)

def same_phone(model, written, phone):
    """The S22 is SM-S901B in Europe and SM-S901U in America."""
    model = str(model).strip(); return model in (written, phone["model"]) or phone["model"].startswith("SM-") and model[:7] == phone["model"][:7] or phone["model"] == "CPH2449" and model in ("CPH2447", "CPH2451")

# Samsung sells these with one chip in Europe and another in America or China, and each has its own lowest ISO. Copies sign as the European one.
CHIPS = ("G991", "S901", "S921")
def same_chip(software): return software[:4] not in CHIPS or software[4:5] == "B"

def day(e):
    try: return datetime.datetime.strptime(str(e.get("DateTimeOriginal")), "%Y:%m:%d %H:%M:%S")
    except ValueError: return None

def anonymous(d):
    """What a file is like, without who, when or where."""
    keep = {k: d.get(k) for k in ("segments", "size", "sampling", "standard_huffman", "restart", "q", "quality", "small", "order") if k in d}; keep["tags"] = {}
    blank = lambda v: [blank(x) for x in v] if isinstance(v, list) and v and isinstance(v[0], list) else [0, v[1]] if isinstance(v, list) and len(v) == 2 else ""
    for ifd, tags in d["tags"].items():
        keep["tags"][ifd] = [[n, kind, count, v if ifd != "gps" and n in KNOWN else blank(v)] for n, kind, count, v in tags]
    return keep | {"era": delator.era(d)}

PERSONAL = {"DateTime", "DateTimeOriginal", "DateTimeDigitized", "SubSecTime", "SubSecTimeOriginal", "SubSecTimeDigitized", "OffsetTime", "OffsetTimeOriginal", "OffsetTimeDigitized", "Artist", "ImageDescription",
            "UserComment", "MakerNote", "Software", "ImageUniqueID"}
# Only the values of these are kept and compared. Of any other field, that it's there and how it's written.
KNOWN = set(delator.NAMES.values()) - PERSONAL

def collect():
    all_ = phones(); values, files, sources, months, names = {}, {}, [], {}, {}; checked = wrong = 0; bad = collections.Counter()
    def who(user): return names.setdefault(user, len(names) + 1)
    for written, phone in all_.items():
        folder = os.path.join(delator.REAL, phone["model"]); rows = json.load(open(os.path.join(folder, "datos.json"), encoding="utf8")); chance = random.Random(written); chance.shuffle(rows)
        if "user" not in rows[0]: sys.exit(f"{written}: run tools/fetch_samples.py 0 \"{phone['model']}\" to know who took each photo")
        count, given = collections.Counter(), collections.Counter(); values[written] = []; files[written] = []; months[written] = []
        for p in rows:
            e = p["exif"]; size = sorted((p["width"], p["height"]), reverse=True); at = day(e)
            if not at or not untouched(e, phone["make"]) or not same_phone(e["Model"], written, phone) or not same_chip(str(e.get("Software"))): continue
            if size in phone["sizes"] and abs(number(e.get("FocalLength")) - phone["focal"]) < 0.02 and count[p["user"]] < PER_PERSON:
                count[p["user"]] += 1; values[written].append([who(p["user"]), *features(e)]); months[written].append(f"{at:%Y-%m}")
            # Any photo of the shape of a whole one may be what somebody shares.
            t, iso = number(e["ExposureTime"]), number(e.get("ISOSpeedRatings"))
            if min(abs(size[0] / size[1] - r) for r in (4 / 3, 16 / 9)) < 0.02 and size[0] >= 3800 and t > 0 and iso > 0 and given[p["user"]] < PER_PERSON:
                given[p["user"]] += 1; moved = at + datetime.timedelta(minutes=chance.randint(-40, 40))
                hdr = phone["key"] in ("s24", "p9", "p9a", "p8") and at >= datetime.datetime(2023, 10, 25)
                turn = e.get("Orientation") if e.get("Orientation") in range(1, 9) else 1; w, h = (p["height"], p["width"]) if turn >= 5 else (p["width"], p["height"])  # Commons gives the size of the turned picture
                sources.append([who(p["user"]), w, h, turn, f"{moved:%H:%M}", f"{t:.9f}", int(iso), e["Model"].strip(), int(hdr)])
        titles = {p["title"]: p for p in rows}
        for row in csv.DictReader(open(os.path.join(folder, "fuentes.tsv"), encoding="utf8"), delimiter="\t", quoting=csv.QUOTE_NONE):
            path = os.path.join(folder, row["file"])
            if not os.path.exists(path): continue
            d = delator.describe(path)
            if not d.get("tags"): continue
            if row["title"] in titles and pair(titles[row["title"]]["exif"].get("ExposureTime")):  # the same photo read both ways has to give the same numbers
                checked += 1; a, b = features(fields(d)), features(titles[row["title"]]["exif"]); off = [n for n, x, y in zip(FEATURES, a, b) if x != y]; bad.update(off); wrong += bool(off)
            if delator.straight(d) and untouched(fields(d), phone["make"]) and same_phone(delator.value(d, "0", "Model"), written, phone) and same_chip(str(delator.value(d, "0", "Software"))) and sorted(d["size"], reverse=True) in phone["sizes"]: files[written].append({"who": who(row["author"]), **anonymous(d)})
        print(f"{written:14} {len(values[written]):4} described by {len({v[0] for v in values[written]}):3} people, {len(files[written]):3} files by {len({f['who'] for f in files[written]})}")
    print(f"read both ways: {checked} photos, {wrong} with some difference: {dict(bad)}")
    random.Random(1).shuffle(sources)
    with open(os.path.join(LAB, "real.json"), "w", encoding="utf8", newline="\n") as f:
        line = lambda v: json.dumps(v, ensure_ascii=False, separators=(",", ":"))
        part = lambda name, group: f'"{name}":{{\n' + ",\n".join(f'{line(k)}:[\n' + ",\n".join(map(line, v)) + "\n]" for k, v in group.items()) + "\n}"
        f.write("{\n" + f'"features":{line(FEATURES)},\n' + part("values", values) + ",\n" + part("files", files) + "\n}\n")
    with open(os.path.join(LAB, "sources.tsv"), "w", encoding="utf8", newline="\n") as f:
        f.write("who\twidth\theight\tturn\ttime\texposure\tiso\tmodel\thdr\n" + "".join("\t".join(map(str, s)) + "\n" for s in sources))
    with open(os.path.join(LAB, "months.tsv"), "w", encoding="utf8", newline="\n") as f:
        for written, all_months in months.items(): f.write(written + "\t" + " ".join(sorted(all_months)) + "\n")
    print(len(sources), "photos to make copies from, by", len({s[0] for s in sources}), "people")

# ---- Attacks. Each says how sure it is that something is a copy; the higher, the surer. ----

def auc(copies, real):
    """How often a copy looks more like a copy than a real photo does. Ties count half."""
    if not len(copies) or not len(real): return math.nan
    a = np.sort(np.asarray(real, float)); c = np.asarray(copies, float)
    return float((np.searchsorted(a, c, "left") + np.searchsorted(a, c, "right")).sum() / 2 / len(a) / len(c))
def points(a): return math.nan if a != a else 200 * (1 - max(a, 0.5))

def guess(real, copies, columns=None, seeds=(0, 1), trees=150):
    """Values: a random forest learns from some people and is examined with others. Gives, for each real photo, how often the copies of its exam looked more like copies than it did. Marks
    of different exams aren't compared, because each forest learned from other photos. Rows start with who took the photo. Trees look at every number at once: the controls in
    test_lab.py catch more that way."""
    from sklearn.ensemble import RandomForestClassifier
    from sklearn.model_selection import StratifiedGroupKFold
    rows = np.array([r[1:] for r in real] + [r[1:] for r in copies], dtype=float); y = np.array([0] * len(real) + [1] * len(copies)); people = np.array([r[0] for r in real] + [r[0] for r in copies])
    if columns: rows = rows[:, [FEATURES.index(c) for c in columns]]
    rows = np.where(np.isnan(rows), -9999, rows); got = np.full((len(seeds), len(y)), np.nan)
    for s in seeds:
        for learn, test in StratifiedGroupKFold(min(5, len(set(people[y == 0]))), shuffle=True, random_state=s).split(rows, y, people):
            sure = RandomForestClassifier(trees, min_samples_leaf=2, max_features=None, class_weight="balanced", random_state=s).fit(rows[learn], y[learn]).predict_proba(rows[test])[:, 1]
            posing = sure[y[test] == 1]; got[seeds.index(s), test] = [auc(posing, [v]) if k == 0 else np.nan for v, k in zip(sure, y[test])]
    own = got[:, :len(real)]; seen = ~np.isnan(own)  # an exam without copies says nothing
    return np.where(seen.any(axis=0), np.nansum(own, axis=0) / np.maximum(seen.sum(axis=0), 1), np.nan)

# Fields that depend on the lens or the moment. Whether they are right is for the other attack to say.
LOOSE = {"FNumber", "Aperture", "MaxAperture", "FocalLength", "FocalLength35", "MeteringMode", "Flash", "LightSource", "DigitalZoom", "Brightness", "ExposureBias", "ExposureMode", "WhiteBalance", "SceneCaptureType", "LensModel", "LensSpecification",
         "SubjectDistanceRange"}

def kind(x):
    """A difference without its details, to count how many photos have it."""
    m = re.match(r"(\[\w+\] \w+) (isn't in real ones|has type|counts in|is missing|is )", x)
    # Samsung changes its tables from photo to photo, so a new one says little. One made with the formula of apps says a lot.
    if x.startswith("tables") and "None, None" not in x: return "tables made with the formula of apps"
    if m: return m.group(1) + {"has type": " is of another type", "counts in": " counts in another unit", "is ": " has another value"}.get(m.group(2), " " + m.group(2))
    return re.match(r"small picture: \w+|block order|blocks|Huffman codes|tables|restart marks|sampling|size|\[\w+\] real photos|.*", x).group()

# All sizes are the phone's, and whether photos say where they were taken is up to each person. Not every place has a known height.
IDLE = {"size", "[gps] real photos", "[0] GPS isn't in real ones", "[0] GPS is missing"} | {f"[gps] {n} {what}" for n in (5, 6) for what in ("isn't in real ones", "is missing")}
def placed(d):
    """Without the block of the place if it doesn't say one: some phones leave it there, empty."""
    return d if any(t[0] == "2" for t in d["tags"].get("gps", [])) else {**d, "tags": {k: v for k, v in d["tags"].items() if k != "gps"}}
def layout(real, copies):
    """Format: sets a real photo apart and lists how it and the copies differ from the rest, which are the same for both and by other people. Gives who took each real one and its
    differences, and for each copy who, its differences and whether it lacks a private block."""
    out = []; loose = LOOSE | {t[0] for d in real + copies for tags in d["tags"].values() for t in tags if t[0] not in KNOWN}; known = {r["who"] for r in real}; real, copies = [placed(d) for d in real], [placed(d) for d in copies]
    for r in real:
        mine = [c for c in copies if c["era"] == r["era"] and c["who"] != r["who"]]
        for other in sorted({c["who"] if c["who"] in known else 0 for c in mine}):
            rest = [o for o in real if o["era"] == r["era"] and o["who"] not in (r["who"], other)]
            if not rest: continue
            look = lambda d: (lambda found, private: (d["who"], {kind(x) for x in found} - IDLE, bool(private)))(*delator.judge(d, rest, loose))
            out.append((look(r), [look(c) for c in mine if (c["who"] if c["who"] in known else 0) == other]))
    return out if len({own[0] for own, _ in out}) >= FILES else []

def weigh(outs):
    """How sure an expert is of each photo, from its differences. The app's code is public, so they can make copies and learn which differences those have and real photos don't: each one
    weighs by how much more often copies have it. [outs] are those of every phone, because the real photos of one are too few to know what is odd. Gives, for each real one, who took it, its
    mark and those of the copies."""
    every = [(who, own) for out in outs for (who, own, _), _ in out]; weighed = []
    for out in outs:
        mine = [(who, k) for _, copies in out for who, k, _ in copies]; learned = {}
        def sure(who, kinds):
            if who not in learned:  # nobody is judged with what their own photos taught
                c = [k for w, k in mine if w != who]; r = [k for w, k in every if w != who]; cs, rs = collections.Counter(x for k in c for x in k), collections.Counter(x for k in r for x in k)
                learned[who] = {x: ((cs[x] + 0.5) / (len(c) + 1), (rs[x] + 0.5) / (len(r) + 1)) for x in cs | rs}
            return sum(math.log(c / r) if x in kinds else math.log((1 - c) / (1 - r)) for x, (c, r) in learned[who].items())
        weighed.append([(who, sure(who, own), [sure(w, k) for w, k, _ in copies]) for (who, own, _), copies in out])
    return weighed

def layout_auc(weighed): return float(np.mean([auc(c, [n]) for _, n, c in weighed])) if weighed else math.nan

def layout_clues(out):
    """What copies have more often than the real photos of the same phone, by how much."""
    if not out: return []
    more = collections.Counter()
    for (_, own, _), copies in out:
        for _, k, _ in copies: more.update({x: 1 / len(copies) / len(out) for x in k})
        more.update({x: -1 / len(out) for x in own})
    return [(k, v) for k, v in more.most_common(5) if v > 0.2]

# ---- The score ----

def load():
    real = json.load(open(os.path.join(LAB, "real.json"), encoding="utf8"))
    if real["features"] != FEATURES: sys.exit("lab/real.json has other numbers. Run: python tools/lab.py collect")
    return real

def read(folder, written):
    out = []
    for p in sorted(glob.glob(os.path.join(COPIES, folder, written, "*.jpg"))): out.append((int(os.path.basename(p)[4:-4]), delator.describe(p)))
    return out

def spread(per_phone, times=300):
    """How much the score would move with other photographers."""
    chance = np.random.default_rng(0); got = []
    for _ in range(times):
        each = []
        for r in per_phone:
            marks = []
            if r["sure"]:
                hits, people = r["sure"]; names = np.unique(people); marks.append(points(np.nanmean(np.concatenate([hits[people == n] for n in chance.choice(names, len(names))]))))
            if r["out"]: marks.append(points(layout_auc([r["out"][i] for i in chance.integers(0, len(r["out"]), len(r["out"]))])))
            each.append(min(marks))
        got.append(np.mean(each))
    return float(np.std(got))

def numbers(job):
    """The attack on the numbers of one phone, with everything and with each clue alone."""
    mine, values = job
    if len({v[0] for v in mine}) < PEOPLE or not values: return None, {}
    return guess(mine, values), {name: points(np.nanmean(guess(mine, values, columns, seeds=(0,), trees=40))) for name, columns in CLUES.items()}

def score(save):
    real = load(); results = []; all_ = phones()
    if not os.path.isdir(COPIES): sys.exit("No copies to attack. Run: ./gradlew -p core-tests copies")
    outs = [layout(real["files"][w], [{"who": who, "era": delator.era(d), **d} for who, d in read("whole", w)]) for w in all_]
    with concurrent.futures.ProcessPoolExecutor(min(4, os.cpu_count() or 1)) as pool:
        attacked = list(pool.map(numbers, [(real["values"][w], [[who, *features(fields(d))] for who, d in read("values", w)]) for w in all_]))
    for (written, phone), out, weighed, (sure, alone) in zip(all_.items(), outs, weigh(outs), attacked):
        private = [p for _, copies in out for _, _, p in copies]
        r = dict(phone=written, given=phone["given"], format=points(layout_auc(weighed)), values=math.nan, private=np.mean(private) if private else math.nan, out=weighed, sure=None, clues=[f"{k} (+{v:.0%})" for k, v in layout_clues(out)])
        if sure is not None:
            r["sure"] = (sure, np.array([v[0] for v in real["values"][written]])); r["values"] = points(np.nanmean(sure))
            r["clues"] += [f"{name} ({p:.0f})" for name, p in sorted(alone.items(), key=lambda x: x[1])[:4] if p < 70]
        r["score"] = min([p for p in (r["format"], r["values"]) if p == p], default=math.nan); results.append(r)
    judged = [r for r in results if r["given"] and r["score"] == r["score"]]; total = float(np.mean([r["score"] for r in judged])); margin = 2 * spread(judged)
    show = lambda v, how="3.0f": "–" if v != v else format(v, how)
    lines = [f"## Lab: {total:.0f} out of 100, give or take {margin:.0f}", "", "100 is no better than tossing a coin, 0 is always caught. A phone's score is the worse of the two attacks. After a clue, how much more often copies have it,",
             "or the score if an expert looked at nothing else.", "", "| Phone | Score | Format | Numbers | Lacks private blocks | What gives it away |", "|---|---|---|---|---|---|"]
    for r in sorted(results, key=lambda r: (not r["given"], r["score"] != r["score"], r["score"])):
        lines.append(f"| {r['phone']}{'' if r['given'] else ' (not for new identities)'} | {show(r['score'])} | {show(r['format'])} | {show(r['values'])} | {show(r['private'], '.0%')} | {'; '.join(r['clues'])} |")
    text = "\n".join(lines); print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"): open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf8").write(text + "\n")
    now = {"score": round(total, 1), "margin": round(margin, 1), "phones": {r["phone"]: round(r["score"], 1) for r in judged}}; path = os.path.join(LAB, "score.json")
    if save:
        with open(path, "w", encoding="utf8", newline="\n") as f: json.dump(now, f, indent=1, ensure_ascii=False); f.write("\n")
        print("\nsaved"); return
    if not os.path.exists(path): return
    old = json.load(open(path, encoding="utf8")); worse = [f"{p}: {old['phones'][p]} → {v}" for p, v in now["phones"].items() if v < old["phones"].get(p, 0) - DROP_ONE]
    print(f"\nbefore: {old['score']}")
    if now["score"] < old["score"] - DROP or worse: sys.exit(f"Copies pass worse for real photos than before: {old['score']} → {now['score']}. " + "; ".join(worse))
    if now["score"] > old["score"] + DROP: print("Better than before. Keep it with: python tools/lab.py score --save")

if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf8")
    if sys.argv[1:] == ["collect"]: collect()
    elif sys.argv[1:2] == ["score"]: score("--save" in sys.argv)
    else: print(__doc__)
