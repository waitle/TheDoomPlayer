"""Natural Earth(공공 영역) 50m 바다·국경·국가 이름을 앱 에셋 하나(app/src/main/assets/map/world.geojson)로 묶는다.

쓰는 법: github.com/nvkelso/natural-earth-vector 의 geojson/ 에서 ne_50m_ocean, ne_50m_admin_0_boundary_lines_land,
ne_50m_admin_0_countries 를 한 폴더에 받은 뒤  python tools/build_world_basemap.py <그 폴더> app/src/main/assets/map/world.geojson
"""
import json, sys, os

src, out = sys.argv[1], sys.argv[2]
P = 2  # 소수 둘째 자리(≈1 km). 확대 7 이하에서만 그리므로 충분하다.

def rnd(c):
    if isinstance(c[0], (int, float)):
        return [round(c[0], P), round(c[1], P)]
    r = [rnd(x) for x in c]
    # 반올림으로 겹친 점은 뺀다.
    if r and isinstance(r[0][0], (int, float)):
        d = [r[0]] + [p for i, p in enumerate(r[1:], 1) if p != r[i - 1]]
        return d
    return r

def lines(g):
    """반올림으로 점이 하나만 남은 선은 MapLibre 가 파일 전체를 거부하므로 뺀다."""
    t, c = g["type"], rnd(g["coordinates"])
    if t == "LineString":
        return {"type": t, "coordinates": c} if len(c) >= 2 else None
    c = [l for l in c if len(l) >= 2]
    return {"type": t, "coordinates": c} if c else None

def polys(g):
    """고리는 점이 넷 이상(닫힌 삼각형)이어야 한다. 바깥 고리가 무너진 다각형은 통째로 뺀다."""
    t, c = g["type"], rnd(g["coordinates"])
    def poly(p):
        if len(p[0]) < 4:
            return None
        return [p[0]] + [r for r in p[1:] if len(r) >= 4]
    if t == "Polygon":
        p = poly(c)
        return {"type": t, "coordinates": p} if p else None
    c = [p for p in (poly(x) for x in c) if p]
    return {"type": t, "coordinates": c} if c else None

def load(n):
    return json.load(open(os.path.join(src, n + ".geojson"), encoding="utf-8"))["features"]

feats = []
for kind, name, fix in (("o", "ne_50m_ocean", polys), ("b", "ne_50m_admin_0_boundary_lines_land", lines)):
    for f in load(name):
        g = fix(f["geometry"])
        if g:
            feats.append({"type": "Feature", "properties": {"k": kind}, "geometry": g})

LANGS = {"ar": "NAME_AR", "es": "NAME_ES", "fa": "NAME_FA", "fr": "NAME_FR", "he": "NAME_HE", "iw": "NAME_HE",
         "ja": "NAME_JA", "ko": "NAME_KO", "ru": "NAME_RU", "tr": "NAME_TR", "uk": "NAME_UK", "zh": "NAME_ZH",
         "en": "NAME_EN", "de": "NAME_DE", "pt": "NAME_PT"}
for f in load("ne_50m_admin_0_countries"):
    p = f["properties"]
    x, y = p.get("LABEL_X"), p.get("LABEL_Y")
    if x is None or y is None:
        continue
    props = {"k": "c", "name": p.get("NAME_EN") or p["NAME"], "r": int(p.get("LABELRANK") or 5)}
    for lang, key in LANGS.items():
        v = p.get(key)
        if v:
            props["name:" + lang] = v
    feats.append({"type": "Feature", "properties": props, "geometry": {"type": "Point", "coordinates": [round(x, P), round(y, P)]}})

with open(out, "w", encoding="utf-8") as o:
    json.dump({"type": "FeatureCollection", "features": feats}, o, ensure_ascii=False, separators=(",", ":"))
print(len(feats), os.path.getsize(out))
