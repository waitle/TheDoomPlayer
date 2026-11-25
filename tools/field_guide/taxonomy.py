"""버섯 목록에서 '버섯이 아닌' 균류(지의류·곰팡이·흰가루병·녹병·항아리곰팡이 등)를 골라 exclude_taxa.json 에 쓴다.

  python -I tools/field_guide/taxonomy.py

규칙: iNaturalist 분류 계통(ancestor_ids)으로 판단한다.
  남기는 강: 주름버섯강·붉은목이강·흰목이강·주발버섯강·동충하초강(Sordariomycetes)·두건버섯강(Leotiomycetes)
  단, 흰가루병과(Erysiphaceae)은 뺀다.
build.py 가 이 파일을 읽어 버섯 목록에서 뺀다.
"""
from __future__ import annotations

import json
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
UA = "field-guide-taxonomy/0.1"
KEEP_CLASSES = ["Agaricomycetes", "Dacrymycetes", "Tremellomycetes", "Pezizomycetes", "Sordariomycetes", "Leotiomycetes"]
DROP_FAMILIES = ["Erysiphaceae"]


def api(path: str, **params) -> dict:
    time.sleep(1.1)
    url = f"https://api.inaturalist.org/v1/{path}" + ("?" + urllib.parse.urlencode(params) if params else "")
    for attempt in range(5):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
                return json.load(r)
        except Exception as e:  # noqa: BLE001
            if attempt == 4:
                raise
            time.sleep(60 if getattr(e, "code", None) == 429 else 5)
    raise RuntimeError


def taxon_id(name: str, rank: str) -> int:
    res = api("taxa", q=name, rank=rank, per_page=5)["results"]
    return next(t["id"] for t in res if t["name"] == name)


def main() -> None:
    data = json.loads((HERE / "species_full.json").read_text(encoding="utf-8"))
    keep = {taxon_id(n, "class"): n for n in KEEP_CLASSES}
    drop = {taxon_id(n, "family"): n for n in DROP_FAMILIES}
    mush = data["mushroom"]
    anc: dict[int, list[int]] = {}
    ids = [e["inat_id"] for e in mush]
    for i in range(0, len(ids), 30):
        for t in api("taxa/" + ",".join(map(str, ids[i:i + 30])))["results"]:
            anc[t["id"]] = t.get("ancestor_ids") or []
    out = {}
    for e in mush:
        a = set(anc.get(e["inat_id"], []))
        cls = next((n for i, n in keep.items() if i in a), None)
        bad = next((n for i, n in drop.items() if i in a), None)
        if cls is None or bad:
            out[f"mushroom/{e['id']}"] = {"ko": e["ko"], "sci": e["sci"], "danger": e["danger"],
                                          "reason": f"family {bad}" if bad else "not a mushroom-forming class"}
    (HERE / "exclude_taxa.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    flagged = [v for v in out.values() if v["danger"] not in ("unknown",)]
    print(f"{len(out)} of {len(mush)} mushroom entries excluded; with a danger rating: {len(flagged)}")
    for v in flagged:
        print("  !", v)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
