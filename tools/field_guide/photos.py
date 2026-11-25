"""species_full.json 의 종마다 자유 라이선스(CC0 / CC BY / CC BY-SA) 사진을 iNaturalist 에서 받는다.

  python -I tools/field_guide/photos.py                # 전체(이어받기)
  python -I tools/field_guide/photos.py --limit 5      # 분류마다 앞 5종만(시험)
  python -I tools/field_guide/photos.py --per 3 --size large

출력
  tools/field_guide/photos/<cat>/<id>/<photo_id>.jpg
  tools/field_guide/photos/credits.json   종 → 사진별 라이선스·저작자·원본 관찰 주소(앱 출처 화면용)
  tools/field_guide/photos/missing.json   자유 라이선스 사진을 못 찾은 종

규칙
  - 사진 라이선스로 거른다(관찰 기록 라이선스가 아님). CC BY-NC 등 비상업 조건은 받지 않는다.
  - 한국 관찰 사진을 먼저, 모자라면 전 세계에서 채운다. 검증(research grade) 관찰만, 추천 많은 순.
  - 한 관찰에서 사진 1장만(같은 개체 반복 방지). 이미 받은 종은 건너뛴다.
  - API 는 모든 스레드 합쳐 초당 1회 이하. 이미지 받기(정적 파일)는 --workers 개까지 동시에.
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "photos"
UA = "field-guide-photos/0.1"
OPEN = "cc0,cc-by,cc-by-sa"
OPEN_SET = set(OPEN.split(","))
PLACE_KR = 6891
CATS = ["mushroom", "plant_edible", "plant_toxic", "snake", "hazard"]
API_GAP = 1.2
LICENSE_NAME = {"cc0": "CC0 1.0", "cc-by": "CC BY 4.0", "cc-by-sa": "CC BY-SA 4.0"}

_last_api = 0.0
_api_lock = threading.Lock()


def fetch(url: str, accept: str = "application/json") -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": accept})
    for attempt in range(5):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.read()
        except Exception as e:  # noqa: BLE001
            code = getattr(e, "code", None)
            if code in (403, 404) or attempt == 4:
                raise
            wait = 30 if code == 429 else 3 * (attempt + 1)
            print(f"    retry in {wait}s: {e}", file=sys.stderr)
            time.sleep(wait)
    raise RuntimeError("unreachable")


def api(path: str, **params) -> dict:
    # 여러 스레드가 함께 써도 API 호출 간격은 전체 합쳐 API_GAP 이상(iNaturalist 권장 분당 60회).
    # 429 를 받으면 모든 스레드가 함께 60초 쉰다(재시도가 속도 제한을 우회하지 않게).
    global _last_api
    url = f"https://api.inaturalist.org/v1/{path}?" + urllib.parse.urlencode(params)
    for attempt in range(6):
        with _api_lock:
            gap = time.time() - _last_api
            if gap < API_GAP:
                time.sleep(API_GAP - gap)
            _last_api = time.time()
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.loads(r.read())
        except Exception as e:  # noqa: BLE001
            if attempt == 5 or getattr(e, "code", None) in (400, 403, 404, 422):
                raise
            backoff = 60 if getattr(e, "code", None) == 429 else 5 * (attempt + 1)
            with _api_lock:
                _last_api = max(_last_api, time.time() + backoff)
            print(f"    api retry ({e}), all workers pause {backoff}s", file=sys.stderr)
    raise RuntimeError("unreachable")


def save_json(path: Path, obj) -> None:
    """임시 파일에 쓰고 바꿔치기. Windows 에서 다른 프로그램이 잠깐 잡고 있으면 몇 번 다시 시도."""
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=1), encoding="utf-8")
    for attempt in range(10):
        try:
            os.replace(tmp, path)
            return
        except OSError:
            time.sleep(0.5 * (attempt + 1))
    raise OSError(f"could not replace {path}")


def find_photos(taxon_id: int, want: int, skip: set = frozenset()) -> list[dict]:
    """skip: 이미 가진 사진·검수 불합격 사진 id(rejects.json). 이 사진들은 고르지 않는다."""
    picked, seen_obs = [], set()
    for place in (PLACE_KR, None):
        params = dict(taxon_id=taxon_id, photo_license=OPEN, quality_grade="research",
                      order_by="votes", per_page=30, photos="true")
        if place:
            params["place_id"] = place
        for o in api("observations", **params)["results"]:
            if o["id"] in seen_obs:
                continue
            for p in o.get("photos") or []:
                lic = (p.get("license_code") or "").lower()
                if lic not in OPEN_SET or not p.get("url") or p["id"] in skip:
                    continue
                picked.append({
                    "photo_id": p["id"],
                    "license": LICENSE_NAME[lic],
                    "attribution": p.get("attribution") or "",
                    "observation": f"https://www.inaturalist.org/observations/{o['id']}",
                    "korea": place == PLACE_KR,
                    "url": p["url"],
                })
                seen_obs.add(o["id"])
                break
            if len(picked) >= want:
                return picked
    return picked


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--per", type=int, default=2, help="종마다 사진 수")
    ap.add_argument("--size", default="medium", choices=["small", "medium", "large"],
                    help="small 240px / medium 500px / large 1024px (긴 변)")
    ap.add_argument("--limit", type=int, default=0, help="분류마다 앞 N종만")
    ap.add_argument("--cats", default=",".join(CATS))
    ap.add_argument("--workers", type=int, default=6, help="동시 처리 종 수(API 호출은 합쳐서 초당 1회)")
    args = ap.parse_args()

    data = json.loads((HERE / "species_full.json").read_text(encoding="utf-8"))
    OUT.mkdir(exist_ok=True)
    credits_path, missing_path = OUT / "credits.json", OUT / "missing.json"
    credits = json.loads(credits_path.read_text(encoding="utf-8")) if credits_path.exists() else {}
    missing = json.loads(missing_path.read_text(encoding="utf-8")) if missing_path.exists() else {}
    rejects_path = OUT / "rejects.json"
    rejects = json.loads(rejects_path.read_text(encoding="utf-8")) if rejects_path.exists() else {}
    restore_path = OUT / "restore.json"  # 불합격이라도 다른 사진이 없어 되살리는 종
    restore = set(json.loads(restore_path.read_text(encoding="utf-8"))["keys"]) if restore_path.exists() else set()

    todo = []
    for cat in args.cats.split(","):
        items = data[cat][: args.limit] if args.limit else data[cat]
        todo += [(cat, e) for e in items]

    todo = [(cat, e) for cat, e in todo
            if (f"{cat}/{e['id']}" not in missing or f"{cat}/{e['id']}" in restore)
            and len(credits.get(f"{cat}/{e['id']}", {}).get("photos", [])) < args.per]
    print(f"{len(todo)} species to fetch, {args.workers} workers", file=sys.stderr)

    def work(cat: str, e: dict) -> tuple[str, dict, list | None]:
        """검색(API, 전역 속도 제한) + 이미지 받기(제한 없이 병렬). 결과 저장은 메인 스레드."""
        key = f"{cat}/{e['id']}"
        have = credits.get(key, {}).get("photos", [])
        skip = {p["photo_id"] for p in have} | (set() if key in restore else set(rejects.get(key, [])))
        photos = find_photos(e["inat_id"], args.per - len(have), skip)
        d = OUT / cat / e["id"]
        saved = []
        for p in photos:
            f = d / f"{p['photo_id']}.jpg"
            if not f.exists():
                url = p["url"].replace("/square.", f"/{args.size}.")
                try:
                    body = fetch(url, accept="image/*")
                except Exception as ex:  # noqa: BLE001
                    print(f"    image failed {url}: {ex}", file=sys.stderr)
                    continue
                if not body.startswith(b"\xff\xd8"):
                    print(f"    not a JPEG, skipped: {url}", file=sys.stderr)
                    continue
                d.mkdir(parents=True, exist_ok=True)
                f.write_bytes(body)
            saved.append({k: v for k, v in p.items() if k != "url"} | {"file": f.relative_to(OUT).as_posix()})
        return cat, e, saved

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futs = [pool.submit(work, cat, e) for cat, e in todo]
        for i, fut in enumerate(as_completed(futs), 1):
            try:
                cat, e, saved = fut.result()
            except Exception as ex:  # noqa: BLE001
                print(f"[{i}/{len(todo)}] search failed: {ex}", file=sys.stderr)
                continue
            key = f"{cat}/{e['id']}"
            have = credits.get(key, {}).get("photos", [])
            if not saved:
                if not have:
                    missing[key] = {"ko": e["ko"], "sci": e["sci"], "inat_id": e["inat_id"]}
                    save_json(missing_path, missing)
                print(f"[{i}/{len(todo)}] {key} ({e['ko']}) no (more) open photo", file=sys.stderr)
                continue
            credits[key] = {"ko": e["ko"], "sci": e["sci"], "danger": e["danger"], "photos": have + saved}
            save_json(credits_path, credits)
            kr = sum(p["korea"] for p in saved)
            print(f"[{i}/{len(todo)}] {key} ({e['ko']}) {len(saved)} photos, {kr} from Korea", file=sys.stderr)

    total = sum(len(v["photos"]) for v in credits.values())
    size = sum(f.stat().st_size for f in OUT.rglob("*.jpg"))
    print(f"done: {len(credits)} species, {total} photos, {size / 1e6:.1f} MB, missing {len(missing)}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    main()
