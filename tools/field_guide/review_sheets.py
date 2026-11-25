"""credits.json 사진을 검수용 밀착 인화지(contact sheet) JPEG 로 만든다. Pillow 필요.

  python tools/field_guide/review_sheets.py [--per-page 35] [--keys keys.json] [--prefix sheet]

출력: tools/field_guide/.cache/review/<prefix>-XXX.jpg + <prefix>-index.json(번호 → 종 키, photo_id)
타일 왼쪽 위 노란 번호(시트-칸)로 불합격을 적는다.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont, ImageOps

HERE = Path(__file__).resolve().parent
PHOTOS = HERE / "photos"
OUT = HERE / ".cache" / "review"
ORDER = ["snake", "plant_toxic", "plant_edible", "mushroom", "hazard"]
COLS, TW, TH, LH = 7, 180, 135, 34
FONT = "C:/Windows/Fonts/malgun.ttf"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--per-page", type=int, default=35)
    ap.add_argument("--keys", help="이 파일(JSON 키 목록)에 있는 종만")
    ap.add_argument("--prefix", default="sheet")
    ap.add_argument("--new-since", help="이 credits.json 백업에 없던 사진만")
    args = ap.parse_args()

    credits = json.loads((PHOTOS / "credits.json").read_text(encoding="utf-8"))
    only = set(json.loads(Path(args.keys).read_text(encoding="utf-8"))) if args.keys else None
    old = None
    if args.new_since:
        old = {(k, p["photo_id"]) for k, v in json.loads(Path(args.new_since).read_text(encoding="utf-8")).items()
               for p in v["photos"]}
    tiles = [(k, v, p) for cat in ORDER for k, v in credits.items()
             if k.startswith(cat + "/") and (only is None or k in only) for p in v["photos"]
             if old is None or (k, p["photo_id"]) not in old]

    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob(f"{args.prefix}-*"):
        old.unlink()
    f_num = ImageFont.truetype(FONT, 16)
    f_lab = ImageFont.truetype(FONT, 12)
    index = {}
    pages = (len(tiles) + args.per_page - 1) // args.per_page
    for pg in range(pages):
        chunk = tiles[pg * args.per_page:(pg + 1) * args.per_page]
        rows = (len(chunk) + COLS - 1) // COLS
        sheet = Image.new("RGB", (COLS * (TW + 4), rows * (TH + LH + 4)), (20, 20, 20))
        d = ImageDraw.Draw(sheet)
        for i, (key, v, p) in enumerate(chunk):
            num = f"{pg + 1}-{i + 1}"
            index[num] = {"key": key, "photo_id": p["photo_id"]}
            x, y = (i % COLS) * (TW + 4), (i // COLS) * (TH + LH + 4)
            try:
                im = ImageOps.fit(Image.open(PHOTOS / p["file"]).convert("RGB"), (TW, TH))
                sheet.paste(im, (x, y))
            except Exception:  # noqa: BLE001
                d.rectangle((x, y, x + TW, y + TH), fill=(120, 0, 0))
            tag = "C" if p.get("source") == "commons" else ("KR" if p.get("korea") else "")
            d.rectangle((x, y, x + 8 + 9 * len(num), y + 20), fill=(255, 230, 0))
            d.text((x + 3, y), num, font=f_num, fill=(0, 0, 0))
            if tag:
                d.text((x + TW - 20, y + 2), tag, font=f_lab, fill=(255, 255, 255), stroke_width=2, stroke_fill=(0, 0, 0))
            color = {"deadly": (255, 110, 110), "toxic": (255, 110, 110), "edible": (120, 255, 120)}.get(v["danger"], (230, 230, 230))
            d.text((x + 2, y + TH + 1), f"{v['ko'] or '-'} · {key.split('/')[0]}"[:24], font=f_lab, fill=color)
            d.text((x + 2, y + TH + 17), v["sci"][:28], font=f_lab, fill=(150, 200, 255))
        sheet.save(OUT / f"{args.prefix}-{pg + 1:03d}.jpg", quality=85)
    (OUT / f"{args.prefix}-index.json").write_text(json.dumps(index, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"{len(tiles)} photos -> {pages} sheets in {OUT}")


if __name__ == "__main__":
    main()
