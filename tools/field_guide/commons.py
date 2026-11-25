"""photos.py 가 자유 라이선스 사진을 못 찾은 종(photos/missing.json)을 위키미디어 커먼즈에서 채운다.

  python -I tools/field_guide/commons.py              # missing.json 전체
  python -I tools/field_guide/commons.py --limit 3    # 시험

찾는 순서(종마다)
  1. Wikidata 에서 학명(P225)으로 항목을 찾아 대표 이미지(P18)
  2. 커먼즈 분류: Wikidata 의 Commons category(P373), 없으면 "Category:<학명>"
  3. 커먼즈 전체 검색: 파일 제목에 학명이 들어간 사진만

받는 사진: CC0 / 퍼블릭 도메인 / CC BY / CC BY-SA 만(NC·ND·GFDL 단독은 제외), JPEG·PNG, 긴 변 500px 썸네일.
찾은 종은 credits.json 에 source="commons" 로 넣고 missing.json 에서 뺀다.
"""
from __future__ import annotations

import argparse
import html
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "photos"
UA = "field-guide-commons/0.1 (offline survival field guide; contact via project maintainer)"
GAP = 1.0
LICENSE_OK = re.compile(r"^(cc0|public domain|pd\b.*|cc by(-sa)? \d(\.\d)?.*)$", re.I)
LICENSE_BAD = re.compile(r"\b(nc|nd)\b", re.I)
_last = 0.0


def get_json(base: str, **params) -> dict:
    global _last
    gap = time.time() - _last
    if gap < GAP:
        time.sleep(GAP - gap)
    _last = time.time()
    params["format"] = "json"
    url = base + "?" + urllib.parse.urlencode(params)
    for attempt in range(5):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.loads(r.read())
        except Exception as e:  # noqa: BLE001
            if attempt == 4:
                raise
            wait = 30 if getattr(e, "code", None) == 429 else 3 * (attempt + 1)
            print(f"    retry in {wait}s: {e}", file=sys.stderr)
            time.sleep(wait)
    raise RuntimeError("unreachable")


def wd(**p) -> dict:
    return get_json("https://www.wikidata.org/w/api.php", **p)


def commons(**p) -> dict:
    return get_json("https://commons.wikimedia.org/w/api.php", **p)


def wikidata_files(sci: str) -> tuple[list[str], str | None]:
    hits = wd(action="query", list="search", srsearch=f'haswbstatement:"P225={sci}"', srlimit=3)
    hits = hits.get("query", {}).get("search", [])
    if not hits:
        return [], None
    ent = wd(action="wbgetentities", ids=hits[0]["title"], props="claims")["entities"]
    claims = next(iter(ent.values())).get("claims", {})
    files = ["File:" + c["mainsnak"]["datavalue"]["value"] for c in claims.get("P18", []) if "datavalue" in c["mainsnak"]]
    cat = next((c["mainsnak"]["datavalue"]["value"] for c in claims.get("P373", []) if "datavalue" in c["mainsnak"]), None)
    return files, cat


IIPARAMS = dict(prop="imageinfo", iiprop="url|mime|extmetadata", iiurlwidth=500,
                iiextmetadatafilter="LicenseShortName|Artist|Credit|ObjectName")


def info_for_titles(titles: list[str]) -> list[dict]:
    if not titles:
        return []
    d = commons(action="query", titles="|".join(titles[:50]), **IIPARAMS)
    pages = d.get("query", {}).get("pages", {}).values()
    order = {t: i for i, t in enumerate(titles)}
    return sorted((p for p in pages if "imageinfo" in p), key=lambda p: order.get(p["title"], 99))


def info_for_category(cat: str) -> list[dict]:
    d = commons(action="query", generator="categorymembers", gcmtitle=f"Category:{cat}", gcmtype="file",
                gcmlimit=30, **IIPARAMS)
    return list(d.get("query", {}).get("pages", {}).values())


def info_for_search(sci: str) -> list[dict]:
    d = commons(action="query", generator="search", gsrsearch=f'"{sci}" filetype:bitmap', gsrnamespace=6,
                gsrlimit=20, **IIPARAMS)
    pages = list(d.get("query", {}).get("pages", {}).values())
    return [p for p in pages if sci.lower() in p["title"].lower()]  # 제목에 학명이 있어야 같은 종으로 본다


def clean(s: str) -> str:
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", s or ""))).strip()


def usable(p: dict) -> dict | None:
    ii = (p.get("imageinfo") or [{}])[0]
    if ii.get("mime") not in ("image/jpeg", "image/png") or not ii.get("thumburl"):
        return None
    m = ii.get("extmetadata", {})
    lic = clean(m.get("LicenseShortName", {}).get("value", ""))
    if not LICENSE_OK.match(lic) or LICENSE_BAD.search(lic):
        return None
    artist = clean(m.get("Artist", {}).get("value", "")) or "Unknown author"
    return {"photo_id": f"commons-{p['pageid']}", "license": lic,
            "attribution": f"{artist}, {lic}, via Wikimedia Commons",
            "observation": ii.get("descriptionurl", ""), "korea": False,
            "source": "commons", "url": ii["thumburl"], "ext": ".png" if ii["mime"] == "image/png" else ".jpg"}


def find(sci: str, want: int, skip: set = frozenset()) -> list[dict]:
    """skip: 이미 가진·검수 불합격 photo_id("commons-<pageid>")."""
    picked, seen = [], set()

    def take(pages: list[dict]) -> bool:
        for p in pages:
            if p.get("pageid") in seen or f"commons-{p.get('pageid')}" in skip:
                continue
            u = usable(p)
            if u:
                seen.add(p["pageid"])
                picked.append(u)
                if len(picked) >= want:
                    return True
        return False

    files, cat = wikidata_files(sci)
    if take(info_for_titles(files)):
        return picked
    for c in dict.fromkeys(x for x in (cat, sci) if x):
        if take(info_for_category(c)):
            return picked
    take(info_for_search(sci))
    return picked


def save_json(path: Path, obj) -> None:
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=1), encoding="utf-8")
    for attempt in range(10):
        try:
            tmp.replace(path)
            return
        except OSError:
            time.sleep(0.5 * (attempt + 1))
    raise OSError(f"could not replace {path}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--per", type=int, default=2)
    ap.add_argument("--limit", type=int, default=0)
    args = ap.parse_args()

    credits_path, missing_path = OUT / "credits.json", OUT / "missing.json"
    credits = json.loads(credits_path.read_text(encoding="utf-8"))
    missing = json.loads(missing_path.read_text(encoding="utf-8"))
    data = json.loads((HERE / "species_full.json").read_text(encoding="utf-8"))
    danger = {f"{c}/{e['id']}": e["danger"] for c in data if isinstance(data[c], list) for e in data[c] if "id" in e and "danger" in e}

    rejects_path = OUT / "rejects.json"
    rejects = json.loads(rejects_path.read_text(encoding="utf-8")) if rejects_path.exists() else {}
    restore_path = OUT / "restore.json"  # 불합격이라도 다른 사진이 없어 되살리는 종
    restore = set(json.loads(restore_path.read_text(encoding="utf-8"))["keys"]) if restore_path.exists() else set()
    # 사진이 하나도 없는 종(missing) + iNat 에서 --per 장을 못 채운 종(검수 불합격 뒤 등)
    short = {k: {"ko": v["ko"], "sci": v["sci"]} for k, v in credits.items() if len(v["photos"]) < args.per}
    todo = {**missing, **short}
    keys = list(todo)[: args.limit] if args.limit else list(todo)
    found = 0
    for i, key in enumerate(keys, 1):
        m = todo[key]
        have = credits.get(key, {}).get("photos", [])
        skip = {str(p["photo_id"]) for p in have} | (set() if key in restore else {str(x) for x in rejects.get(key, [])})
        try:
            photos = find(m["sci"], args.per - len(have), skip)
        except Exception as ex:  # noqa: BLE001
            print(f"[{i}/{len(keys)}] {key} failed: {ex}", file=sys.stderr)
            continue
        saved = []
        d = OUT / key
        for p in photos:
            f = d / f"{p['photo_id']}{p['ext']}"
            if not f.exists():
                try:
                    req = urllib.request.Request(p["url"], headers={"User-Agent": UA})
                    with urllib.request.urlopen(req, timeout=60) as r:
                        body = r.read()
                except Exception as ex:  # noqa: BLE001
                    print(f"    image failed {p['url']}: {ex}", file=sys.stderr)
                    continue
                if not (body.startswith(b"\xff\xd8") or body.startswith(b"\x89PNG")):
                    continue
                d.mkdir(parents=True, exist_ok=True)
                f.write_bytes(body)
                time.sleep(GAP)
            saved.append({k: v for k, v in p.items() if k not in ("url", "ext")} | {"file": f.relative_to(OUT).as_posix()})
        if saved:
            credits[key] = {"ko": m["ko"], "sci": m["sci"], "danger": danger.get(key, ""), "photos": have + saved}
            missing.pop(key, None)
            save_json(credits_path, credits)
            save_json(missing_path, missing)
            found += 1
        print(f"[{i}/{len(keys)}] {key} ({m['ko']}) {len(saved)} commons photos", file=sys.stderr)
    print(f"done: filled {found}/{len(keys)}, still missing {len(missing)}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    main()
