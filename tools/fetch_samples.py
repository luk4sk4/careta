"""Downloads freely licensed photos by phone model from Wikimedia Commons into pruebas/fotos, to compare real files with Careta's copies.

What a photo says comes from the API, fifty at a time (datos.json). Only a few files come from the servers that keep them, one by one
and slowly, because they ask for that: the first is whole and of the rest just the first 256 KB. If they still say no, this stops.
fuentes.tsv says who made each one and under which licence. Nothing here is part of the app.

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

def get(url, span=None):
    for attempt in range(3):
        try: return U.urlopen(U.Request(url, headers=AGENT | ({"Range": f"bytes={span}"} if span else {})), timeout=40).read()
        except urllib.error.HTTPError as e:
            if e.code != 429: raise
            time.sleep(max(30 * (attempt + 1), int(e.headers.get("Retry-After") or 0)))
    sys.exit("The server keeps saying we ask too much. Try another day.")

def listing(category):
    """Original files only, taking turns between photographers so one person's habits don't stand for a phone."""
    found, more = collections.defaultdict(list), {}
    for _ in range(3):
        q = dict(action="query", format="json", formatversion=2, generator="categorymembers", gcmtitle=f"Category:Taken with {category}", gcmtype="file", gcmlimit=50,
                 prop="imageinfo", iiprop="url|size|user|extmetadata|mime|metadata", iiextmetadatafilter="LicenseShortName", **more)
        r = json.loads(get("https://commons.wikimedia.org/w/api.php?" + P.urlencode(q)))
        for p in r.get("query", {}).get("pages", []):
            i = p.get("imageinfo", [{}])[0]
            if i.get("mime") == "image/jpeg" and i["size"] > 700_000: found[i["user"]].append((p["title"], i))
        more = r.get("continue")
        if not more: break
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
            json.dump([{"title": t, "width": i["width"], "height": i["height"], "size": i["size"], "exif": {m["name"]: m["value"] for m in i.get("metadata") or []}} for t, i in items], f, ensure_ascii=False)
        # Untouched ones: the camera's own size, no editor.
        def plain(i):
            m = {x["name"]: x["value"] for x in i.get("metadata") or []}
            return m.get("Model") and not any(w in str(m.get("Software", "")).lower() for w in ("adobe", "gimp", "snapseed", "photo", "picasa", "lightroom"))
        with open(os.path.join(folder, "fuentes.tsv"), "w", encoding="utf8") as f:
            f.write("file\tsize\twidth\theight\tauthor\tlicence\ttitle\turl\n")
            for n, (title, i) in enumerate([x for x in items if plain(x[1])][:many]):
                url = i["url"].split("?")[0]; name = f"{n:03d}" + (".head" if n else ".jpg"); path = os.path.join(folder, name)
                if not os.path.exists(path):
                    data = get(url, f"0-{HEAD - 1}" if n else None); time.sleep(PAUSE)
                    with open(path, "wb") as o: o.write(data)
                f.write("\t".join(map(str, (name, i["size"], i["width"], i["height"], i["user"], i.get("extmetadata", {}).get("LicenseShortName", {}).get("value", "?"), title, url))) + "\n"); f.flush()
        print(model, len(items), "described", flush=True)

if __name__ == "__main__": main()
