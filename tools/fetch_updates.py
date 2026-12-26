"""Writes core/Updates.kt: every system version Samsung released in Europe for the phones of the catalogue, with its day, from Samsung's
public update pages. Run it now and then, so that copies of today's photos don't come from a phone that stopped updating.

    python tools/fetch_updates.py
"""
import html, os, re, time, urllib.request as U

PHONES = {"s24": "SM-S921B", "s23": "SM-S911B", "s22": "SM-S901B", "s21": "SM-G991B", "s21fe": "SM-G990B", "a54": "SM-A546B", "a35": "SM-A356B", "a34": "SM-A346B"}
SITE = "https://doc.samsungmobile.com/"
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "main", "java", "app", "careta", "core", "Updates.kt")

def get(path):
    time.sleep(1)
    with U.urlopen(U.Request(SITE + path, headers={"User-Agent": "Mozilla/5.0"}), timeout=40) as r: return r.read().decode("utf8", "replace")

def versions(model):
    # Not every region has a page for every phone. All are European.
    for region in ("EUX", "PHE", "SEB", "DBT"):
        try: page = re.search(rf"{model}/\d+/eng\.html", get(f"{model}/{region}/doc.html"))
        except OSError: continue
        if page: break
    text = re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", get(page.group()))))
    found = re.findall(r"Build Number\s*:\s*(\S+)\s*Android version\s*:\s*\D*?(\d+).{0,30}?Release Date\s*:\s*(\d{4}-\d\d-\d\d)", text)
    out = []
    for build, android, day in sorted(found, key=lambda x: x[2]):
        if not out or out[-1][1] != build: out.append((day, build, android))
    assert len(out) > 15 and all(b.startswith(model[3:]) for _, b, _ in out), (model, out[:3])
    return out

if __name__ == "__main__":
    lines = []
    for key, model in PHONES.items():
        all_ = versions(model); print(key, len(all_), all_[0], all_[-1])
        rows = [" ".join(f"{d}/{b}/{a}" for d, b, a in all_[i:i + 6]) for i in range(0, len(all_), 6)]
        lines.append(f'        "{key}" to (\n            "' + ' " +\n            "'.join(rows) + '"\n        ),')
    with open(OUT, "w", encoding="utf8", newline="\n") as f:
        f.write('package app.careta.core\n\nimport java.time.LocalDate\n\n/** A system version: the day it came out, its name and its Android. */\ndata class Update(val day: LocalDate, val name: String, val android: Int)\n\n'
                "/** What Samsung released in Europe. Written by tools/fetch_updates.py from Samsung's public lists; don't change it by hand. */\nobject Updates {\n    private val all = mapOf(\n" + "\n".join(lines) +
                "\n    )\n\n    fun of(phone: String): List<Update> = all[phone]?.split(' ')?.map { it.split('/').let { (day, name, android) -> Update(LocalDate.parse(day), name, android.toInt()) } }.orEmpty()\n}\n")
