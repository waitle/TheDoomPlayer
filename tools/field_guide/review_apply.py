"""검수 결과를 반영한다.

  python -I tools/field_guide/review_apply.py

1. review_tiles.txt 의 불합격 타일 → .cache/review/sheet-index.json 으로 (종 키, photo_id) 를 찾아
   photos/rejects.json 에 누적한다. photos.py·commons.py 는 이 사진을 다시 받지 않는다.
2. 불합격 사진 파일을 지우고 credits.json 에서 뺀다.
3. exclude_taxa.json(taxonomy.py) 의 '버섯 아닌 균류' 를 species_full.json·credits·missing 에서 빼고 사진 폴더를 지운다.
이후 photos.py → commons.py 를 다시 돌리면 모자란 사진을 다른 사진으로 채운다.
"""
from __future__ import annotations

import json
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
PHOTOS = HERE / "photos"


def load(p: Path, default):
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else default


def dump(p: Path, obj) -> None:
    p.write_text(json.dumps(obj, ensure_ascii=False, indent=1), encoding="utf-8")


def main() -> None:
    rev = HERE / ".cache" / "review"
    index = load(rev / "sheet-index.json", {})
    index |= {"r" + k: v for k, v in load(rev / "recheck-index.json", {}).items()}  # 2차 검수 타일
    index |= {"s" + k: v for k, v in load(rev / "recheck2-index.json", {}).items()}  # 3차 검수 타일
    index |= {"t" + k: v for k, v in load(rev / "recheck3-index.json", {}).items()}  # 4차 검수 타일
    tiles = [t for line in (HERE / "review_tiles.txt").read_text(encoding="utf-8").splitlines()
             if not line.startswith("#") for t in line.split()]
    credits = load(PHOTOS / "credits.json", {})
    missing = load(PHOTOS / "missing.json", {})
    rejects: dict[str, list] = load(PHOTOS / "rejects.json", {})
    restore = set(load(PHOTOS / "restore.json", {}).get("keys", []))  # 이 종들은 불합격 사진도 지우지 않는다

    removed = 0
    for t in tiles:
        hit = index.get(t)
        if hit is None:
            print(f"unknown tile {t}", file=sys.stderr)
            continue
        key, pid = hit["key"], hit["photo_id"]
        if pid not in rejects.setdefault(key, []):
            rejects[key].append(pid)
        v = credits.get(key)
        if not v or key in restore:
            continue
        for p in [p for p in v["photos"] if p["photo_id"] == pid]:
            (PHOTOS / p["file"]).unlink(missing_ok=True)
            v["photos"].remove(p)
            removed += 1
    for key in [k for k, v in credits.items() if not v["photos"]]:
        del credits[key]

    exclude = load(HERE / "exclude_taxa.json", {})
    for key in exclude:
        credits.pop(key, None)
        missing.pop(key, None)
        shutil.rmtree(PHOTOS / key, ignore_errors=True)
    data = load(HERE / "species_full.json", {})
    before = len(data["mushroom"])
    data["mushroom"] = [e for e in data["mushroom"] if f"mushroom/{e['id']}" not in exclude]
    dump(HERE / "species_full.json", data)

    dump(PHOTOS / "rejects.json", rejects)
    dump(PHOTOS / "credits.json", credits)
    dump(PHOTOS / "missing.json", missing)
    short = sum(1 for v in credits.values() if len(v["photos"]) < 2)
    print(f"rejected photos removed: {removed}; non-mushroom taxa dropped: {before - len(data['mushroom'])}; "
          f"species now short of photos: {short}; no photo at all (not in credits): "
          f"{sum(len(data[c]) for c in ('mushroom', 'plant_edible', 'plant_toxic', 'snake', 'hazard')) - len(credits)}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
