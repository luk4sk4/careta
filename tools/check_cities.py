"""Checks that the neighbourhoods of the catalogue are where they should be: nobody takes photos in the middle of a lake, or at a height their
street doesn't have. Asks OpenStreetMap for the water and Open-Meteo for the ground, about places anyone can look up.

    python tools/check_cities.py                    all of core/Catalog.kt
    python tools/check_cities.py Lyon Turin         only these
    python tools/check_cities.py find "Pigneto, Roma" ...   where a neighbourhood is
"""
import json, math, os, random, re, sys, time, urllib.parse as P, urllib.request as U

CATALOG = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "main", "java", "app", "careta", "core", "Catalog.kt")
RADIUS = 900  # Generator.AREA_METRES
AGENT = {"User-Agent": "city-list-checker/1.0"}

def get(url, data=None):
    for wait in (0, 8, 20):
        time.sleep(wait)
        try:
            with U.urlopen(U.Request(url, data=data, headers=AGENT), timeout=40) as r: return json.load(r)
        except OSError as e: last = e
    raise last

def circle(lat, lon, n):
    pick = random.Random(1); out = []
    for _ in range(n):
        d, a = RADIUS * math.sqrt(pick.random()), pick.random() * 2 * math.pi
        out.append((lat + d * math.cos(a) / 111320, lon + d * math.sin(a) / (111320 * math.cos(math.radians(lat)))))
    return out

def inside(p, ring):
    odd = False
    for (a, b), (c, d) in zip(ring, ring[1:] + ring[:1]):
        if (b > p[1]) != (d > p[1]) and p[0] < (c - a) * (p[1] - b) / (d - b) + a: odd = not odd
    return odd

def rings(ways):
    """Joins the pieces of an outline that share their ends."""
    ways = [w for w in ways if len(w) > 1]; out = []
    while ways:
        ring = ways.pop()
        while ring[0] != ring[-1]:
            i = next((i for i, w in enumerate(ways) if ring[-1] in (w[0], w[-1])), None)
            if i is None: break
            w = ways.pop(i); ring = ring + (w if w[0] == ring[-1] else w[::-1])[1:]
        if ring[0] == ring[-1]: out.append(ring)
    return out

def water(cities):
    """The share of each circle that is water, and whether the sea is in it."""
    parts = "".join(f'(way(around:{RADIUS},{a},{b})[natural=water];relation(around:{RADIUS},{a},{b})[natural=water];way(around:{RADIUS},{a},{b})[natural=coastline];);out geom;out count;' for a, b in cities)
    groups = [[]]
    for x in get("https://overpass-api.de/api/interpreter", ("data=" + P.quote("[out:json][timeout:35];" + parts)).encode())["elements"]:
        if x["type"] == "count": groups.append([])
        else: groups[-1].append(x)
    for (a, b), found in zip(cities, groups):
        flat = lambda g: [(q["lat"], q["lon"]) for q in g]; areas = []; sea = False
        for x in found:
            if x.get("tags", {}).get("natural") == "coastline": sea = True
            elif x["type"] == "way": areas.append(flat(x["geometry"]))
            else: areas += rings([flat(m["geometry"]) for m in x["members"] if m.get("role") != "inner" and "geometry" in m])
        points = circle(a, b, 400); yield sum(any(inside(p, r) for r in areas) for p in points) / 4, sea

if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf8")
    if sys.argv[1:2] == ["find"]:
        for q in sys.argv[2:]:
            r = get("https://nominatim.openstreetmap.org/search?" + P.urlencode({"q": q, "format": "jsonv2", "limit": 2})); time.sleep(1.2)
            print(q, "|", *[f"{float(x['lat']):.4f}, {float(x['lon']):.4f} {x['type']} {x['display_name'][:70]} |" for x in r])
    else:
        with open(CATALOG, encoding="utf8") as f: all_ = re.findall(r'City\("([^"]+)", "([^"]+)", ([-\d.]+), ([-\d.]+), (\d+)', f.read())
        if sys.argv[1:]: all_ = [c for c in all_ if c[0] in sys.argv[1:]]
        for i in range(0, len(all_), 5):
            some = all_[i:i + 5]; at = [(float(c[2]), float(c[3])) for c in some]; points = [p for a in at for p in circle(*a, 19)]
            ground = get("https://api.open-meteo.com/v1/elevation?" + P.urlencode({"latitude": ",".join(f"{p[0]:.5f}" for p in points), "longitude": ",".join(f"{p[1]:.5f}" for p in points)}, safe=","))["elevation"]
            for (key, area, _, _, height), g, (wet, sea) in zip(some, [sorted(ground[k * 19:k * 19 + 19]) for k in range(5)], water(at)):
                odd = [w for w, bad in ((f"water {wet:.1f}%", wet > 3), ("the sea is inside", sea), (f"height {height}, really {g[9]:.0f}", abs(int(height) - g[9]) > 6), (f"goes from {g[1]:.0f} to {g[-2]:.0f} m", g[-2] - g[1] > 60)) if bad]
                print(f"{key}, {area}: {'; '.join(odd) or 'fine'} (water {wet:.1f}%, {g[0]:.0f}-{g[9]:.0f}-{g[-1]:.0f} m)", flush=True)
            time.sleep(2)
