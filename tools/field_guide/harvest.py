"""도감 후보 종을 공개 데이터에서 긁어 모은다.

출처
  - iNaturalist: 한국(place 6891)에서 검증(research grade)된 종, 한국어 이름, 관찰 수, 대표 사진 라이선스
  - Wikidata P789(edibility): 버섯 식독 분류
  - Agroscope TPPT(스위스 독성식물·식물독소 DB): 독성 속(genus) 신호

출력: tools/field_guide/candidates/{mushroom,plant,snake,hazard}.csv
사람이 검토해 species.json 으로 옮기는 재료다. 그대로 앱에 넣지 않는다.

  python -I tools/field_guide/harvest.py
"""
from __future__ import annotations

import csv
import io
import json
import sys
import time
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "candidates"
CACHE = HERE / ".cache"
UA = "field-guide-harvest/0.1"
PLACE_KR = 6891
OPEN_LICENSES = {"cc0", "cc-by", "cc-by-sa"}

TAXA = {
    "mushroom": 47170,  # Fungi
    "plant": 47126,     # Plantae
    "snake": 85553,     # Serpentes
}
# 사람에게 위험한 동물 묶음(독·물림·쏘임). iNaturalist taxon id 는 아래 이름으로 조회해 채운다.
HAZARD_GROUPS = [
    "Vespidae", "Apis", "Ixodida", "Scolopendridae", "Latrodectus", "Cheiracanthium",
    "Loxosceles", "Scorpiones", "Cnidaria", "Tetraodontidae", "Scorpaenidae",
    "Synanceiidae", "Dasyatidae", "Conidae", "Hapalochlaena", "Plotosidae",
    "Paederus", "Meloidae", "Lymantriinae", "Limacodidae", "Ursidae", "Sus scrofa",
]

WD_EDIBILITY = {
    "Q19888591": "deadly",
    "Q359511": "toxic",
    "Q1169875": "psychoactive",
    "Q19888537": "caution",
    "Q62102033": "edible_cooked",
    "Q654236": "edible",
    "Q19888517": "edible",
    "Q4317894": "inedible",
    "Q1686195": "medicinal",
    "Q19888579": "allergenic",
}
# 한 종에 값이 여럿이면 위험한 쪽을 남긴다.
DANGER_RANK = ["deadly", "toxic", "psychoactive", "caution", "allergenic",
               "edible_cooked", "edible", "inedible", "medicinal"]

TPPT_URL = "https://www.agroscope.admin.ch/dam/de/sd-web/ty8Qf1mgVGOk/tppt-xls.xlsx"


def get(url: str, params: dict | None = None, accept: str = "application/json") -> bytes:
    if params:
        url += "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": accept})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.read()
        except Exception as e:  # noqa: BLE001
            if attempt == 3:
                raise
            print(f"  retry {attempt + 1}: {e}", file=sys.stderr)
            time.sleep(3 * (attempt + 1))
    raise RuntimeError("unreachable")


def inat(path: str, **params) -> dict:
    time.sleep(1.1)  # iNaturalist 권장: 초당 1회
    return json.loads(get(f"https://api.inaturalist.org/v1/{path}", params))


def species_counts(taxon_id: int) -> list[dict]:
    rows, page = [], 1
    while True:
        d = inat("observations/species_counts", place_id=PLACE_KR, taxon_id=taxon_id,
                 quality_grade="research", locale="ko", preferred_place_id=PLACE_KR,
                 per_page=500, page=page)
        for r in d["results"]:
            t = r["taxon"]
            photo = t.get("default_photo") or {}
            rows.append({
                "inat_id": t["id"],
                "sci": t["name"],
                "rank": t.get("rank"),
                "ko": t.get("preferred_common_name") or "",
                "obs_kr": r["count"],
                "family": "",
                "ancestor_ids": t.get("ancestor_ids") or [],
                "photo_license": (photo.get("license_code") or "").lower(),
                "photo_open": (photo.get("license_code") or "").lower() in OPEN_LICENSES,
                "photo_attr": photo.get("attribution") or "",
            })
        print(f"  taxon {taxon_id} page {page}: {len(rows)}/{d['total_results']}", file=sys.stderr)
        if len(rows) >= d["total_results"] or not d["results"]:
            return rows
        page += 1


def wikidata_edibility() -> dict[str, str]:
    q = """SELECT ?name ?e WHERE { ?x wdt:P789 ?e ; wdt:P225 ?name }"""
    CACHE.mkdir(exist_ok=True)
    cached = CACHE / "wikidata_p789.csv"
    if cached.exists():
        raw = cached.read_bytes()
    else:
        raw = get("https://query.wikidata.org/sparql", {"query": q}, accept="text/csv")
        cached.write_bytes(raw)
    best: dict[str, str] = {}
    for row in csv.DictReader(io.StringIO(raw.decode("utf-8"))):
        val = WD_EDIBILITY.get(row["e"].rsplit("/", 1)[-1])
        if not val:
            continue
        name = row["name"].strip()
        cur = best.get(name)
        if cur is None or DANGER_RANK.index(val) < DANGER_RANK.index(cur):
            best[name] = val
    return best


def tppt_toxic_genera() -> dict[str, str]:
    """TPPT Remarks 시트: 속 이름 → 독성 설명. 'untoxic' 언급만 있는 속은 뺀다."""
    CACHE.mkdir(exist_ok=True)
    path = CACHE / "tppt.xlsx"
    if not path.exists():
        path.write_bytes(get(TPPT_URL, accept="*/*"))
    ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
    z = zipfile.ZipFile(path)
    ss = ["".join(t.text or "" for t in si.iter(f"{{{ns['m']}}}t"))
          for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)]

    def rows(sheet: str):
        for r in ET.fromstring(z.read(f"xl/worksheets/{sheet}")).find("m:sheetData", ns):
            out = []
            for c in r:
                v = c.find("m:v", ns)
                v = v.text if v is not None else ""
                out.append(ss[int(v)] if c.get("t") == "s" else v)
            yield out

    genera: dict[str, str] = {}
    for r in list(rows("sheet4.xml"))[1:]:  # Remarks
        if not r or not r[0].strip():
            continue
        comment = r[1] if len(r) > 1 else ""
        if "untoxic" in comment.lower() and "toxic" not in comment.lower().replace("untoxic", ""):
            continue
        genera[r[0].strip()] = comment
    for r in list(rows("sheet2.xml"))[1:]:  # Plants: 속이 Remarks 에 없으면 추가
        if len(r) > 4 and r[4].strip():
            genera.setdefault(r[4].strip(), "")
    return genera


def write_csv(name: str, rows: list[dict], cols: list[str]) -> None:
    OUT.mkdir(exist_ok=True)
    with open(OUT / f"{name}.csv", "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=cols, extrasaction="ignore")
        w.writeheader()
        w.writerows(rows)
    print(f"{name}: {len(rows)} -> {OUT / (name + '.csv')}", file=sys.stderr)


def main() -> None:
    base_cols = ["sci", "ko", "rank", "obs_kr", "danger", "source", "photo_open", "photo_license", "inat_id", "photo_attr"]

    print("Wikidata edibility…", file=sys.stderr)
    wd = wikidata_edibility()
    print(f"  {len(wd)} taxa with P789", file=sys.stderr)

    print("Fungi…", file=sys.stderr)
    fungi = species_counts(TAXA["mushroom"])
    for r in fungi:
        r["danger"] = wd.get(r["sci"], "")
        r["source"] = "wikidata:P789" if r["danger"] else ""
    fungi.sort(key=lambda r: (DANGER_RANK.index(r["danger"]) if r["danger"] else 99, -r["obs_kr"]))
    write_csv("mushroom", fungi, base_cols)

    print("TPPT…", file=sys.stderr)
    genera = tppt_toxic_genera()
    print(f"  {len(genera)} toxic-signal genera", file=sys.stderr)

    print("Plants…", file=sys.stderr)
    plants = species_counts(TAXA["plant"])
    for r in plants:
        genus = r["sci"].split()[0]
        if genus in genera:
            r["danger"] = "toxic_genus?"
            r["source"] = "tppt:" + genera[genus][:120]
        else:
            r["danger"], r["source"] = "", ""
    plants.sort(key=lambda r: (r["danger"] == "", -r["obs_kr"]))
    write_csv("plant", plants, base_cols)

    print("Snakes…", file=sys.stderr)
    snakes = species_counts(TAXA["snake"])
    for r in snakes:
        r["danger"], r["source"] = "", ""
    write_csv("snake", snakes, base_cols)

    print("Hazard animals…", file=sys.stderr)
    hazard = []
    for g in HAZARD_GROUPS:
        hits = inat("taxa", q=g, per_page=5)["results"]
        t = next((h for h in hits if h["name"] == g), None)
        if not t:
            print(f"  ! no taxon for {g}", file=sys.stderr)
            continue
        for r in species_counts(t["id"]):
            r["danger"], r["source"] = "", f"group:{g}"
            hazard.append(r)
    write_csv("hazard", hazard, base_cols)


if __name__ == "__main__":
    main()
