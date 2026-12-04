"""Fetch placeholder imagery for the HTML prototype.

Posters: Wikipedia page images (film posters, for internal prototype only).
Backdrops: Wikimedia Commons freely-licensed photos matching each film's mood.
Writes assets/img/*, assets/credits.json, and assets/images.js.
"""
import json, os, re, sys, time, urllib.parse, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IMG = os.path.join(ROOT, "assets", "img")
os.makedirs(IMG, exist_ok=True)
UA = {"User-Agent": "ReelPrototype/0.1 (local design prototype)"}

FILMS = {
    # id: (wiki title, commons backdrop query)
    "mood": ("In_the_Mood_for_Love", "Hong Kong night alley neon"),
    "chungking": ("Chungking_Express", "Mong Kok neon night street"),
    "farewell": ("Farewell_My_Concubine_(film)", "Beijing opera stage"),
    "yiyi": ("Yi_Yi", "Taipei night skyline apartment"),
    "bullets": ("Let_the_Bullets_Fly", "China steam locomotive mountains"),
    "dune": ("Dune:_Part_Two", "sand dunes desert sunset"),
    "br2049": ("Blade_Runner_2049", "orange fog city sunset"),
    "parasite": ("Parasite_(2019_film)", "Seoul rain night street"),
    "sister": ("Our_Little_Sister", "Kamakura Enoshima sea"),
    "sunrise": ("Before_Sunrise", "Vienna street night"),
    "blossoms": ("Blossoms_Shanghai", "Shanghai neon night street"),
    "perfect": ("Perfect_Days", "Tokyo street trees morning sunlight"),
    "anatomy": ("Anatomy_of_a_Fall", "French Alps snow cabin"),
    "season": ("The_Long_Season", "autumn railway China"),
    "burning": ("Burning_(2018_film)", "rural field sunset Korea"),
    "pastlives": ("Past_Lives_(film)", "New York subway station"),
    "shoplifters": ("Shoplifters", "Tokyo night alley"),
}


def get(url, binary=False):
    last_err = None
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers=UA)
            with urllib.request.urlopen(req, timeout=25) as r:
                data = r.read()
            return data if binary else json.loads(data.decode("utf-8"))
        except Exception as e:
            last_err = e
            time.sleep(1.5 * (attempt + 1))
    raise last_err


def save(url, name):
    ext = os.path.splitext(urllib.parse.urlparse(url).path)[1].lower() or ".jpg"
    if ext not in (".jpg", ".jpeg", ".png", ".webp"):
        ext = ".jpg"
    path = os.path.join(IMG, name + ext)
    with open(path, "wb") as f:
        f.write(get(url, binary=True))
    return os.path.basename(path)


def poster(title):
    d = get("https://en.wikipedia.org/api/rest_v1/page/summary/" + urllib.parse.quote(title))
    src = (d.get("originalimage") or d.get("thumbnail") or {}).get("source")
    return src.split("?")[0] if src else None


def backdrop(query, used):
    params = {
        "action": "query", "format": "json", "generator": "search",
        "gsrsearch": query + " filetype:bitmap", "gsrnamespace": 6, "gsrlimit": 25,
        "prop": "imageinfo", "iiprop": "url|size|extmetadata", "iiurlwidth": 1600,
    }
    d = get("https://commons.wikimedia.org/w/api.php?" + urllib.parse.urlencode(params))
    pages = sorted((d.get("query") or {}).get("pages", {}).values(), key=lambda p: p.get("index", 99))
    for p in pages:
        ii = (p.get("imageinfo") or [{}])[0]
        w, h = ii.get("width", 0), ii.get("height", 0)
        if w < 1000 or w < h * 1.3 or p["title"] in used:
            continue
        meta = ii.get("extmetadata", {})
        artist = re.sub("<[^>]+>", "", meta.get("Artist", {}).get("value", "")).strip()
        if "Internet Archive" in artist:
            continue
        lic = meta.get("LicenseShortName", {}).get("value", "")
        return ii.get("thumburl") or ii["url"], p["title"], artist, lic
    return None


def main():
    out = os.path.join(ROOT, "assets", "credits.json")
    credits = json.load(open(out, encoding="utf-8")) if os.path.exists(out) else {}
    used = {v.get("backdropSource") for v in credits.values() if v.get("backdropSource")}
    only = set(sys.argv[1:])

    for fid, (wiki, q) in FILMS.items():
        if only and fid not in only:
            continue
        entry = credits.get(fid, {})
        if not entry.get("poster"):
            try:
                src = poster(wiki)
                if src:
                    entry["poster"] = save(src, fid + "-poster")
                    entry["posterSource"] = "en.wikipedia.org/wiki/" + wiki
            except Exception as e:
                print("poster fail", fid, e, flush=True)
        if not entry.get("backdrop"):
            try:
                b = backdrop(q, used)
                if b:
                    url, title, artist, lic = b
                    used.add(title)
                    entry["backdrop"] = save(url, fid + "-bg")
                    entry["backdropSource"] = title
                    entry["backdropCredit"] = f"{artist} / {lic}"
            except Exception as e:
                print("backdrop fail", fid, e, flush=True)
        credits[fid] = entry
        print(fid, entry.get("poster"), entry.get("backdrop"), flush=True)

    json.dump(credits, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
    manifest = {k: {"poster": v.get("poster"), "backdrop": v.get("backdrop")} for k, v in credits.items()}
    js_path = os.path.join(ROOT, "assets", "images.js")
    with open(js_path, "w", encoding="utf-8") as f:
        f.write("window.IMAGES = " + json.dumps(manifest, ensure_ascii=False, indent=2) + ";\n")
    print("Wrote", js_path, flush=True)


if __name__ == "__main__":
    main()
