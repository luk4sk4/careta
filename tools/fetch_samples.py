"""Downloads freely licensed photos by phone model from Wikimedia Commons into pruebas/fotos, to compare real files with Careta's copies.

What a photo says comes from the API, fifty at a time (datos.json). Only a few files come from the servers that keep them, one by one
and slowly, because they ask for that: the first is whole and of the rest just the first 256 KB. If they still say no, this stops.
fuentes.tsv says who made each one and under which licence. Nothing here is part of the app. Asking again for more files keeps the ones
there are, with their numbers. With 0 files it only renews the descriptions.

    python tools/fetch_samples.py [files per model] [model ...]
"""
import collections, json, os, sys, time, urllib.error, urllib.parse as P, urllib.request as U

# Model as the file says it: category on Commons.
MODELS = {
    "SM-S911B": "Samsung Galaxy S23", "SM-S901B": "Samsung Galaxy S22 5G", "SM-G991B": "Samsung Galaxy S21 5G", "SM-A546B": "Samsung Galaxy A54 5G",
    "Pixel 8": "Google Pixel 8", "Pixel 7": "Google Pixel 7", "Pixel 7a": "Google Pixel 7a", "Pixel 6a": "Google Pixel 6a", "2211133G": "Xiaomi 13", "CPH2449": "OnePlus 11 5G",
    "SM-S921B": "Samsung Galaxy S24", "SM-S928B": "Samsung Galaxy S24 Ultra", "SM-S918B": "Samsung Galaxy S23 Ultra", "SM-S908B": "Samsung Galaxy S22 Ultra 5G", "SM-A346B": "Samsung Galaxy A34 5G",
    "SM-A536B": "Samsung Galaxy A53 5G", "SM-A356B": "Samsung Galaxy A35 5G", "SM-G990B": "Samsung Galaxy S21 FE 5G", "Pixel 6": "Google Pixel 6", "Pixel 7 Pro": "Google Pixel 7 Pro", "Pixel 8 Pro": "Google Pixel 8 Pro",
    "Pixel 8a": "Google Pixel 8a", "Pixel 9": "Google Pixel 9", "Pixel 9a": "Google Pixel 9a", "Redmi Note 8 Pro": "Xiaomi Redmi Note 8 Pro", "M2004J19C": "Xiaomi Redmi Note 9", "OnePlus Nord": "OnePlus Nord", "NE2213": "OnePlus 10 Pro 5G",
}
AGENT = {"User-Agent": "metadata-test-fetcher/1.0 (offline metadata tests)"}
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "pruebas", "fotos")
HEAD, PAUSE = 256 * 1024, 8
# Commons lists by title, and one person gives many alike. Starting at many letters finds more people than reading on.
LETTERS = ["", "2", "5", "A", "B", "C", "D", "F", "G", "I", "K", "L", "M", "O", "P", "R", "S", "T", "V", "W"]

def get(url, span=None):
    for attempt in range(3):
        try: return U.urlopen(U.Request(url, headers=AGENT | ({"Range": f"bytes={span}"} if span else {})), timeout=40).read()
        except urllib.error.HTTPError as e:
            if e.code != 429: raise
            time.sleep(max(30 * (attempt + 1), int(e.headers.get("Retry-After") or 0)))
    sys.exit("The server keeps saying we ask too much. Try another day.")

def listing(category):
    """Original files only, taking turns between photographers so one person's habits don't stand for a phone."""
    found, seen = collections.defaultdict(list), set()
    for letter in LETTERS:
        q = dict(action="query", format="json", formatversion=2, generator="categorymembers", gcmtitle=f"Category:Taken with {category}", gcmtype="file", gcmlimit=50,
                 prop="imageinfo", iiprop="url|size|user|extmetadata|mime|metadata", iiextmetadatafilter="LicenseShortName", gcmstartsortkeyprefix=letter)
        r = json.loads(get("https://commons.wikimedia.org/w/api.php?" + P.urlencode(q)))
        for p in r.get("query", {}).get("pages", []):
            i = p.get("imageinfo", [{}])[0]; new = p["title"] not in seen; seen.add(p["title"])
            if new and i.get("mime") == "image/jpeg" and i["size"] > 700_000: found[i["user"]].append((p["title"], i))
    people = list(found.values())
    while people:
        for files in list(people):
            yield files.pop(0)
            if not files: people.remove(files)

def main():
    many = int((sys.argv[1:2] or ["6"])[0])
    for model in sys.argv[2:] or list(MODELS):
        folder = os.path.join(OUT, model); os.makedirs(folder, exist_ok=True)
        items = list(listing(MODELS[model]))
        with open(os.path.join(folder, "datos.json"), "w", encoding="utf8") as f:
            json.dump([{"title": t, "width": i["width"], "height": i["height"], "size": i["size"], "user": i["user"], "exif": {m["name"]: m["value"] for m in i.get("metadata") or []}} for t, i in items], f, ensure_ascii=False)
        # Untouched ones: the camera's own size, no editor.
        def plain(i):
            m = {x["name"]: x["value"] for x in i.get("metadata") or []}
            return m.get("Model") and not any(w in str(m.get("Software", "")).lower() for w in ("adobe", "gimp", "snapseed", "photo", "picasa", "lightroom"))
        # Those already here keep their number: a new photo on Commons would otherwise move the rest.
        table = os.path.join(folder, "fuentes.tsv"); rows = open(table, encoding="utf8").read().splitlines()[1:] if os.path.exists(table) else []
        here = {r.split("\t")[6] for r in rows}; number = max([int(r[:3]) for r in rows], default=-1) + 1
        for title, i in [x for x in items if plain(x[1]) and x[0] not in here][:max(0, many - len(rows))]:
            url = i["url"].split("?")[0]; name = f"{number:03d}" + (".head" if number else ".jpg")
            data = get(url, f"0-{HEAD - 1}" if number else None); time.sleep(PAUSE); number += 1
            with open(os.path.join(folder, name), "wb") as o: o.write(data)
            rows.append("\t".join(map(str, (name, i["size"], i["width"], i["height"], i["user"], i.get("extmetadata", {}).get("LicenseShortName", {}).get("value", "?"), title, url))))
            with open(table, "w", encoding="utf8") as f: f.write("\n".join(["file\tsize\twidth\theight\tauthor\tlicence\ttitle\turl", *rows]) + "\n")
        print(model, len(items), "described by", len({i["user"] for _, i in items}), "people,", len(rows), "files", flush=True)

if __name__ == "__main__": main()
