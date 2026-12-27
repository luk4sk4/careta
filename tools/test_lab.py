"""Attacks the lab itself, with real photos on both sides. Untouched ones have to pass, and each planted mistake has to be caught.

    python tools/test_lab.py
"""
import copy, math, random, unittest
import numpy as np
import delator, lab

REAL = lab.load()

def halves(rows, who, seed):
    """Two groups of photographers."""
    people = sorted({who(r) for r in rows}); random.Random(seed).shuffle(people); some = set(people[: len(people) // 2])
    return [r for r in rows if who(r) in some], [r for r in rows if who(r) not in some]

def put(**new):
    def spoil(row): return [row[0]] + [new[n](v) if n in new and v is not None else v for n, v in zip(lab.FEATURES, row[1:])]
    return spoil

NUMBERS = {
    "a brightness that doesn't match the exposure": put(**{"brightness off": lambda v: v + 1.5}),
    "an ISO no camera of this maker picks": put(**{"iso tens": lambda v: 7.0, "iso third": lambda v: 0.0}),
    "a fraction of a second with the wrong digits": put(**{"subsec digits": lambda v: 6.0 if v < 5 else 3.0}),
    "an aperture of another lens": put(fnumber=lambda v: v + 0.4, aperture=lambda v: v + 0.6),
}

def app(d): d["q"] = [delator.LUMA, delator.CHROMA]; d["quality"] = [50, 50]
def codes(d): d["standard_huffman"] = False
def gone(d): d["tags"]["exif"] = [t for t in d["tags"]["exif"] if t[0] != "ExposureProgram"]
def kind(d):
    for t in d["tags"]["exif"]:
        if t[0] == "ISO": t[1] = 4
def colour(d): d["sampling"] = "11 11 11"
def unit(d):
    for t in d["tags"]["exif"]:
        if t[0] == "FocalLength": t[3] = [t[3][0], 7]
def extra(d): d["tags"]["0"].append(["Artist2", 2, 4, "x"])
LAYOUT = {"the tables of an app": app, "Huffman codes of an app": codes, "a missing field": gone, "a field of another type": kind, "colour kept as no phone does": colour, "a number in another unit": unit, "a field phones don't write": extra}

def numbers(spoil=None):
    """The mean score when half of the photographers pose as copies."""
    marks = []
    for phone, rows in REAL["values"].items():
        if len({r[0] for r in rows}) < 2 * lab.PEOPLE: continue
        one, two = halves(rows, lambda r: r[0], phone)
        # Both ways round, so that a group of better photographers doesn't tip the result.
        for real, posing in ((one, two), (two, one)): marks.append(float(np.nanmean(lab.guess(real, [spoil(r) for r in posing] if spoil else posing, seeds=(0,), trees=60))))
    print(f"  how often the expert is right: {np.mean(marks):.2f}, between {min(marks):.2f} and {max(marks):.2f}")
    return float(np.mean([lab.points(m) for m in marks])), len(marks)

def layouts(spoil=None):
    """The mean score when each real photo poses as a copy for the others."""
    outs = []
    for rows in REAL["files"].values():
        posing = copy.deepcopy(rows)
        for d in posing if spoil else []: spoil(d)
        outs.append(lab.layout(rows, posing))
    marks = [lab.layout_auc(w) for w in lab.weigh(outs) if w]
    print(f"  how often the expert is right: {np.mean(marks):.2f}, between {min(marks):.2f} and {max(marks):.2f}")
    return float(np.mean([lab.points(m) for m in marks])), len(marks)

class Lab(unittest.TestCase):
    def test_real_numbers_pass(self):
        mark, n = numbers(); print(f"\nuntouched numbers: {mark:.0f} ({n} tries)"); self.assertGreater(n, 5); self.assertGreater(mark, 75)

    def test_real_layouts_pass(self):
        mark, n = layouts(); print(f"\nuntouched layouts: {mark:.0f} ({n} phones)"); self.assertGreater(n, 7); self.assertGreater(mark, 80)

    def test_spoilt_numbers_are_caught(self):
        for name, spoil in NUMBERS.items():
            with self.subTest(name): mark, _ = numbers(spoil); print(f"\n{name}: {mark:.0f}"); self.assertLess(mark, 40)

    def test_spoilt_layouts_are_caught(self):
        for name, spoil in LAYOUT.items():
            with self.subTest(name): mark, _ = layouts(spoil); print(f"\n{name}: {mark:.0f}"); self.assertLess(mark, 40)

    def test_counting(self):
        self.assertEqual(lab.auc([2, 3], [0, 1]), 1); self.assertEqual(lab.auc([1], [1]), 0.5); self.assertEqual(lab.points(1), 0); self.assertEqual(lab.points(0.5), 100); self.assertEqual(lab.points(0.3), 100)
        self.assertTrue(math.isnan(lab.auc([], [1])))

    def test_an_unknown_height_is_no_clue(self):
        one = next(d for rows in REAL["files"].values() for d in rows if d["tags"].get("gps")); tall, taller, lost = (copy.deepcopy(one) for _ in range(3))
        for d, unit in ((tall, 1), (taller, 100), (lost, 0)): d["tags"]["gps"] = [["6", 5, 1, [0, unit]]]
        said = lambda d, real: [x for x in lab.delator.judge(d, [real])[0] if x.startswith("[gps] 6")]
        self.assertEqual(said(tall, lost), []); self.assertEqual(said(lost, tall), []); self.assertEqual(len(said(taller, tall)), 1)

    def test_nobody_can_be_found(self):
        """What goes to the repository says nothing about who took a photo, when or where."""
        for rows in REAL["files"].values():
            for d in rows:
                for ifd, tags in d["tags"].items():
                    for name, _, _, v in tags:
                        if ifd == "gps" or name not in lab.KNOWN: self.assertTrue(v == "" or all(x == [0, x[1]] for x in v) if not isinstance(v, list) or not v or isinstance(v[0], list) else v[0] == 0, (ifd, name, v))

if __name__ == "__main__": unittest.main()
