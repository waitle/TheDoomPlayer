"""MapCatalog.kt 에 적힌 지도를 Planetiler 로 만들어 <out>/<group>/<name>.pmtiles 에 둔다.

  python build_maps.py --jar planetiler.jar --out maps/v6 [--only kr,kosovo] [--work work] [--xmx 8g]

원본은 Geofabrik 발췌본(https://download.geofabrik.de/<group>/<name>-latest.osm.pbf)이다.
카탈로그 경로가 Geofabrik 경로와 같으므로 지도를 더할 때는 MapCatalog.kt 만 고치면 된다.
끝나면 파일 크기를 적어 주니 MapCatalog.kt 의 bytes 를 그 값으로 맞춘다.
이미 있는 결과물은 건너뛴다(다시 만들려면 지운다).
"""
import argparse, os, re, subprocess, sys

here = os.path.dirname(os.path.abspath(__file__))
catalog = os.path.join(here, "..", "..", "app", "src", "main", "java", "com", "magicconch", "survival", "map", "MapCatalog.kt")

ap = argparse.ArgumentParser()
ap.add_argument("--jar", required=True, help="planetiler.jar (https://github.com/onthegomap/planetiler/releases)")
ap.add_argument("--out", required=True, help="결과 폴더. 그대로 maps/v6 에 올린다")
ap.add_argument("--work", default="work", help="내려받은 원본과 임시 파일을 두는 폴더")
ap.add_argument("--only", default="", help="쉼표로 나눈 지도 id (없으면 전부)")
ap.add_argument("--xmx", default="8g", help="자바 힙. 큰 나라(프랑스·독일·미국)는 16g 이상")
args = ap.parse_args()

entries = re.findall(r'CatalogEntry\("([^"]+)", MapGroup\.\w+, "([^"]+)\.pmtiles"', open(catalog, encoding="utf-8").read())
only = {s for s in args.only.split(",") if s}
unknown = only - {i for i, _ in entries}
if unknown:
    sys.exit("모르는 지도 id: " + ", ".join(sorted(unknown)))

work = os.path.abspath(args.work)
os.makedirs(os.path.join(work, "sources"), exist_ok=True)
done = []
for mid, path in entries:
    if only and mid not in only:
        continue
    dst = os.path.abspath(os.path.join(args.out, path + ".pmtiles"))
    if not os.path.exists(dst):
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        part = dst + ".part.pmtiles"
        cmd = [
            "java", "-Xmx" + args.xmx, "-jar", os.path.abspath(args.jar),
            "--download", "--force",
            "--osm-url=https://download.geofabrik.de/%s-latest.osm.pbf" % path,
            "--osm-path=" + os.path.join(work, "sources", path.replace("/", "_") + ".osm.pbf"),
            "--output=" + part,
            "--maxzoom=14",
        ]
        print(">", mid, flush=True)
        # 해안선·호수·Natural Earth 는 work/data/sources 에 한 번만 받는다.
        if subprocess.call(cmd, cwd=work) != 0:
            sys.exit("실패: " + mid)
        os.replace(part, dst)
    done.append((mid, os.path.getsize(dst)))

print()
for mid, size in done:
    print('%-28s %dL' % (mid, size))
