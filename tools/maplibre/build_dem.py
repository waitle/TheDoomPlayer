"""MapCatalog.kt 에 적힌 지도마다 그 지역의 고도 묶음을 만들어 <out>/<group>/<name>.hgt.zip 에 둔다.

  python build_dem.py --out maps/v6 [--only kr,kosovo] [--work work] [--arcsec 3]

지역의 테두리는 Geofabrik 의 .poly(https://download.geofabrik.de/<group>/<name>.poly)에서 읽고,
거기에 걸치는 위경도 1도 칸의 고도(SRTM .hgt)를 AWS 공개 지형 데이터(skadi)에서 받아 zip 하나로 묶는다.
바다뿐인 칸은 넣지 않는다. 앱은 이 묶음을 지도와 같이 받아 음영기복 타일로 바꾼다.
--arcsec 3(기본)은 1초 자료를 3초(약 90 m)로 줄여 담는다. 음영기복에는 충분하고 크기는 1/9 이다.
이미 있는 결과물은 건너뛴다(다시 만들려면 지운다). 표준 라이브러리만 쓴다.
"""
import argparse, array, gzip, math, os, re, sys, urllib.error, urllib.request, zipfile
from concurrent.futures import ThreadPoolExecutor

here = os.path.dirname(os.path.abspath(__file__))
catalog = os.path.join(here, "..", "..", "app", "src", "main", "java", "com", "magicconch", "survival", "map", "MapCatalog.kt")
POLY = "https://download.geofabrik.de/%s.poly"
SKADI = "https://s3.amazonaws.com/elevation-tiles-prod/skadi/%s/%s.hgt.gz"
N1, N3 = 3601, 1201
AGENT = {"User-Agent": "build_dem.py"}


def fetch(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=120) as r:
        return r.read()


def rings(text):
    """.poly 의 바깥 테두리들. 구멍(!)은 버린다(칸을 넉넉히 잡는 쪽이 안전하다)."""
    out, cur, hole = [], None, False
    for line in text.splitlines()[1:]:
        t = line.split()
        if not t:
            continue
        if t[0] == "END":
            if cur is not None:
                if not hole and len(cur) >= 3:
                    out.append(cur)
                cur = None
            continue
        if cur is None:
            cur, hole = [], t[0].startswith("!")
        elif len(t) >= 2:
            cur.append((float(t[0]), float(t[1])))
    return out


def inside(x, y, pts):
    hit = False
    for (x1, y1), (x2, y2) in zip(pts, pts[1:] + pts[:1]):
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            hit = not hit
    return hit


def cells_of(polys):
    """테두리에 걸치거나 안에 든 1도 칸(남서쪽 끝의 위도, 경도)."""
    out = set()
    for pts in polys:
        for (x1, y1), (x2, y2) in zip(pts, pts[1:] + pts[:1]):
            n = int(max(abs(x2 - x1), abs(y2 - y1)) / 0.02) + 1
            for i in range(n + 1):
                t = i / n
                out.add((math.floor(y1 + (y2 - y1) * t), math.floor(x1 + (x2 - x1) * t)))
        xs = [p[0] for p in pts]
        ys = [p[1] for p in pts]
        for la in range(math.floor(min(ys)), math.floor(max(ys)) + 1):
            for lo in range(math.floor(min(xs)), math.floor(max(xs)) + 1):
                if (la, lo) not in out and inside(lo + 0.5, la + 0.5, pts):
                    out.add((la, lo))
    return {(la, lo) for la, lo in out if -90 <= la < 90 and -180 <= lo < 180}


def name(la, lo):
    return "%s%02d%s%03d" % ("N" if la >= 0 else "S", abs(la), "E" if lo >= 0 else "W", abs(lo))


def cell(work, cname, arcsec):
    """칸 하나의 .hgt 바이트. 자료가 없거나(바다) 전부 0 이면 None."""
    cache = os.path.join(work, "dem", cname + ".hgt.gz")
    if not os.path.exists(cache):
        try:
            data = fetch(SKADI % (cname[:3], cname))
        except urllib.error.HTTPError as e:
            if e.code in (403, 404):
                data = b""
            else:
                raise
        with open(cache + ".part", "wb") as f:
            f.write(data)
        os.replace(cache + ".part", cache)
    if os.path.getsize(cache) == 0:
        return None
    raw = gzip.open(cache).read()
    if len(raw) != N1 * N1 * 2:
        if len(raw) == N3 * N3 * 2 and arcsec == 3:
            return raw if raw.strip(b"\0") else None
        sys.exit("크기가 다른 고도 파일: %s (%d)" % (cname, len(raw)))
    if not raw.strip(b"\0"):
        return None
    if arcsec == 1:
        return raw
    # 세 표본마다 하나씩 고른다(양 끝 표본은 이웃 칸과 겹치는 자리 그대로 남는다).
    a = array.array("h")
    a.frombytes(raw)
    out = array.array("h")
    for row in range(0, N1, 3):
        out.extend(a[row * N1:(row + 1) * N1:3])
    return out.tobytes()


ap = argparse.ArgumentParser()
ap.add_argument("--out", required=True, help="결과 폴더. 지도(.pmtiles)와 같은 폴더를 준다")
ap.add_argument("--work", default="work", help="내려받은 원본을 두는 폴더")
ap.add_argument("--only", default="", help="쉼표로 나눈 지도 id (없으면 전부)")
ap.add_argument("--arcsec", type=int, default=3, choices=(1, 3), help="담을 해상도(초)")
args = ap.parse_args()

entries = re.findall(r'CatalogEntry\("([^"]+)", MapGroup\.\w+, "([^"]+)\.pmtiles"', open(catalog, encoding="utf-8").read())
only = {s for s in args.only.split(",") if s}
unknown = only - {i for i, _ in entries}
if unknown:
    sys.exit("모르는 지도 id: " + ", ".join(sorted(unknown)))

work = os.path.abspath(args.work)
os.makedirs(os.path.join(work, "dem"), exist_ok=True)
done = []
for mid, path in entries:
    if only and mid not in only:
        continue
    dst = os.path.abspath(os.path.join(args.out, path + ".hgt.zip"))
    if not os.path.exists(dst):
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        names = sorted(name(la, lo) for la, lo in cells_of(rings(fetch(POLY % path).decode("utf-8"))))
        print(">", mid, len(names), "칸", flush=True)
        with ThreadPoolExecutor(8) as pool:
            got = list(pool.map(lambda n: cell(work, n, args.arcsec), names))
        kept = [(n, d) for n, d in zip(names, got) if d is not None]
        if not kept:
            sys.exit("고도 자료가 없다: " + mid)
        with zipfile.ZipFile(dst + ".part", "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for n, d in kept:
                z.writestr(n + ".hgt", d)
        os.replace(dst + ".part", dst)
    with zipfile.ZipFile(dst) as z:
        done.append((mid, os.path.getsize(dst), len(z.namelist()), sum(i.file_size for i in z.infolist())))

print()
for mid, size, count, raw in done:
    print("%-28s %4d 칸  묶음 %d 바이트  풀면 %d 바이트" % (mid, count, size, raw))
