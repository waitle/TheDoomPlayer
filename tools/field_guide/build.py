"""harvest.py 결과(candidates/*.csv) + curated_ko.json + species.json(손으로 쓴 메모) → species_full.json

  python -I tools/field_guide/build.py

규칙
  - 위험도는 curated_ko(국명 기준 수기 목록) > Wikidata P789 순. 둘이 식용/독으로 엇갈리면 conflicts 에 남긴다.
  - 버섯은 한국 관찰 종을 모두 넣고, 식독을 모르면 unknown("먹지 말 것")으로 둔다.
  - 식물은 curated 에 있는 것만 넣는다. TPPT 독성 속 신호만 있는 종은 review_toxic_genus 로 따로 낸다.
  - curated 국명이 한국 관찰 목록에 없으면 iNaturalist 이름 검색으로 학명을 찾는다(관찰 0).
"""
from __future__ import annotations

import csv
import json
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
CAND = HERE / "candidates"
UA = "field-guide-build/0.1"
EDIBLE = {"edible", "edible_cooked"}
BAD = {"deadly", "toxic", "psychoactive"}


def load_csv(name: str) -> list[dict]:
    with open(CAND / f"{name}.csv", encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    for r in rows:
        r["obs_kr"] = int(r["obs_kr"] or 0)
        r["photo_open"] = r["photo_open"] == "True"
    return rows


def inat_lookup_ko(ko: str, iconic: str) -> dict | None:
    time.sleep(1.1)
    url = "https://api.inaturalist.org/v1/taxa?" + urllib.parse.urlencode(
        {"q": ko, "locale": "ko", "per_page": 10, "iconic_taxa": iconic})
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
        res = json.load(r)["results"]
    for t in res:
        if (t.get("preferred_common_name") or "") == ko and t.get("rank") in ("species", "subspecies", "variety", "genus"):
            photo = t.get("default_photo") or {}
            lic = (photo.get("license_code") or "").lower()
            return {"sci": t["name"], "ko": ko, "inat_id": t["id"], "obs_kr": 0, "rank": t["rank"],
                    "photo_license": lic, "photo_open": lic in {"cc0", "cc-by", "cc-by-sa"},
                    "photo_attr": photo.get("attribution") or ""}
    return None


def inat_lookup_sci(sci: str) -> dict | None:
    time.sleep(1.1)
    url = "https://api.inaturalist.org/v1/taxa?" + urllib.parse.urlencode({"q": sci, "per_page": 10, "locale": "ko"})
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
        res = json.load(r)["results"]
    t = next((t for t in res if t["name"] == sci), None)
    if t is None:
        return None
    photo = t.get("default_photo") or {}
    lic = (photo.get("license_code") or "").lower()
    return {"sci": sci, "ko": "", "inat_id": t["id"], "obs_kr": 0, "rank": t.get("rank"),
            "photo_license": lic, "photo_open": lic in {"cc0", "cc-by", "cc-by-sa"},
            "photo_attr": photo.get("attribution") or ""}


def entry(cat: str, r: dict, danger: str, sources: list[str], note: str = "") -> dict:
    e = {"id": r["sci"].lower().replace(" ", "-"), "cat": cat, "ko": r["ko"], "sci": r["sci"],
         "danger": danger, "sources": sources, "obs_kr": r["obs_kr"], "inat_id": int(r["inat_id"]),
         "photo_open": r["photo_open"]}
    if note:
        e["note"] = note
    return e


def main() -> None:
    curated = json.loads((HERE / "curated_ko.json").read_text(encoding="utf-8"))
    seed = json.loads((HERE / "species.json").read_text(encoding="utf-8"))
    seed_notes = {}
    for k in ("mushroom", "plant_edible", "plant_toxic", "snake"):
        for s in seed[k]:
            if s.get("note"):
                seed_notes[s["ko"].split("(")[0]] = s["note"]
                seed_notes[s["sci"]] = s["note"]

    report = {"unmatched": [], "conflicts": [], "looked_up": []}

    def curated_map(cat: str) -> dict[str, str]:
        m = {}
        for level, names in curated[cat].items():
            for n in names:
                m.setdefault(n, level)
        return m

    def resolve(cat: str, rows: list[dict], iconic: str) -> dict[str, dict]:
        """curated 국명 → 행. 없으면 iNat 검색."""
        by_ko, by_sci = {}, {r["sci"]: r for r in rows}
        for r in rows:
            if r["ko"]:
                by_ko.setdefault(r["ko"], r)
        alias = curated.get("sci_alias", {})
        out = {}
        for ko in curated_map(cat):
            r = by_ko.get(ko)
            if r is None and ko in alias:
                r = by_sci.get(alias[ko]) or inat_lookup_sci(alias[ko])
                if r is not None:
                    r = {**r, "ko": ko}
                    report["looked_up"].append(f"{cat}:{ko}={r['sci']} (alias)")
            if r is None:
                r = inat_lookup_ko(ko, iconic)
                if r is None:
                    report["unmatched"].append(f"{cat}:{ko}")
                    continue
                report["looked_up"].append(f"{cat}:{ko}={r['sci']}")
            out[ko] = r
        return out

    result: dict[str, list] = {}

    # ---- 버섯
    fungi = load_csv("mushroom")
    cm = curated_map("mushroom")
    hit = resolve("mushroom", fungi, "Fungi")
    seen = set()
    mush = []
    for ko, r in hit.items():
        wd = next((f["danger"] for f in fungi if f["sci"] == r["sci"]), "")
        danger = cm[ko]
        src = ["curated_ko"] + (["wikidata:" + wd] if wd else [])
        if wd and ((danger in EDIBLE and wd in BAD) or (danger in BAD and wd in EDIBLE)):
            report["conflicts"].append(f"{ko} {r['sci']}: curated={danger} wikidata={wd}")
        mush.append(entry("mushroom", r, danger, src, seed_notes.get(ko) or seed_notes.get(r["sci"], "")))
        seen.add(r["sci"])
    for r in fungi:
        if r["sci"] in seen:
            continue
        wd = r["danger"]
        danger = {"edible_cooked": "caution", "inedible": "unknown", "medicinal": "unknown",
                  "allergenic": "caution", "": "unknown"}.get(wd, wd)
        mush.append(entry("mushroom", r, danger, ["wikidata:" + wd] if wd else ["inat"], seed_notes.get(r["sci"], "")))
    # taxonomy.py 가 고른 '버섯 아닌 균류'(지의류·흰가루병·녹병 등)는 뺀다
    exclude_path = HERE / "exclude_taxa.json"
    exclude = json.loads(exclude_path.read_text(encoding="utf-8")) if exclude_path.exists() else {}
    result["mushroom"] = [e for e in mush if f"mushroom/{e['id']}" not in exclude]

    # ---- 식물
    plants = load_csv("plant")
    cm = curated_map("plant")
    hit = resolve("plant", plants, "Plantae")
    seen = set()
    p_ed, p_tx = [], []
    for ko, r in hit.items():
        if r["sci"] in seen:
            continue
        seen.add(r["sci"])
        danger = cm[ko]
        e = entry("plant", r, danger, ["curated_ko"], seed_notes.get(ko) or seed_notes.get(r["sci"], ""))
        (p_ed if danger in ("edible", "caution") else p_tx).append(e)
    result["plant_edible"] = p_ed
    result["plant_toxic"] = p_tx
    review = [{"ko": r["ko"], "sci": r["sci"], "obs_kr": r["obs_kr"], "tppt": r["source"]}
              for r in plants if r["danger"] == "toxic_genus?" and r["sci"] not in seen]
    review.sort(key=lambda x: -x["obs_kr"])

    # ---- 뱀
    venom = {"Gloydius", "Rhabdophis", "Laticauda", "Hydrophis"}
    snakes = [entry("snake", r, "deadly" if r["sci"].split()[0] in venom else "harmless", ["inat"],
                    seed_notes.get(r["ko"]) or seed_notes.get(r["sci"], ""))
              for r in load_csv("snake")]
    result["snake"] = snakes

    # ---- 위험 동물(위험도는 묶음 단위로 나중에 검토)
    result["hazard"] = [dict(entry("hazard", r, "review", [r["source"]]), group=r["source"].split(":", 1)[1])
                        for r in load_csv("hazard")]

    result["knot"] = seed["knot"]

    for k in ("mushroom", "plant_edible", "plant_toxic", "snake", "hazard"):
        result[k].sort(key=lambda e: (["deadly", "toxic", "psychoactive", "caution", "edible", "harmless",
                                       "unknown", "review"].index(e["danger"]), -e["obs_kr"]))
    out = {"version": time.strftime("%Y-%m-%d"), **result}
    (HERE / "species_full.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    (HERE / "review_toxic_genus.json").write_text(json.dumps(review, ensure_ascii=False, indent=1), encoding="utf-8")
    (HERE / "build_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")

    for k, v in result.items():
        if k == "knot":
            print(f"{k}: {len(v)}")
            continue
        by = {}
        for e in v:
            by[e["danger"]] = by.get(e["danger"], 0) + 1
        print(f"{k}: {len(v)} {by} open_photo={sum(e['photo_open'] for e in v)}")
    print(f"unmatched={len(report['unmatched'])} looked_up={len(report['looked_up'])} "
          f"conflicts={len(report['conflicts'])} review_toxic_genus={len(review)}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
