"""MapLibre 오프라인 자산을 app/src/main/assets/map/ 에 만든다.

입력 폴더(인자 1)에는 OpenFreeMap 에서 받은 것이 있어야 한다.
  liberty.json                      https://tiles.openfreemap.org/styles/liberty
  ofm.json ofm.png ofm@2x.json ofm@2x.png   https://tiles.openfreemap.org/sprites/ofm_f384/
  fonts/Noto Sans Regular/*.pbf, fonts/Noto Sans Bold/*.pbf   https://tiles.openfreemap.org/fonts/

한자(U+3400..9FFF)와 한글 음절(U+AC00..D6FF) 글리프는 넣지 않는다. 기기 글꼴로 그린다(localIdeographFontFamily).
"""
import json, os, shutil, sys

src = sys.argv[1]
out = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "main", "assets", "map")
shutil.rmtree(out, ignore_errors=True)
os.makedirs(out)

FONTS = {"Noto Sans Regular": "NotoSans-Regular", "Noto Sans Bold": "NotoSans-Bold", "Noto Sans Italic": "NotoSans-Regular"}

def local(start):
    return 0x3400 <= start <= 0x9FFF or 0xAC00 <= start <= 0xD6FF

style = json.load(open(os.path.join(src, "liberty.json"), encoding="utf-8"))
style["sources"] = {}
style["glyphs"] = "asset://map/fonts/{fontstack}/{range}.pbf"
style["sprite"] = "asset://map/sprite"
layers = []
for l in style["layers"]:
    if l["type"] in ("raster", "fill-extrusion"):
        continue
    if l["id"] == "building":
        # Liberty 는 14 이상에서 건물을 입체(building-3d, fill-extrusion)로만 그린다. 입체는 빼므로 평면 건물을 끝까지 이어 그린다.
        l.pop("maxzoom", None)
        l["paint"]["fill-outline-color"] = ["interpolate", ["linear"], ["zoom"], 13, "hsla(35,6%,79%,0.32)", 14, "hsl(35,6%,79%)", 16, "hsl(35,6%,70%)"]
    if l["id"] == "poi_r7":
        l["minzoom"] = 15  # 편의점·식당처럼 순위가 낮은 장소도 한 단계 일찍 보이게 한다.
    if l["id"] == "poi_r20":
        l["minzoom"] = 16
    font = l.get("layout", {}).get("text-font")
    if font:
        l["layout"]["text-font"] = [FONTS[font[0]]]
    layers.append(l)
    if l["id"] == "poi_transit":
        # Liberty 에는 산봉우리가 없다. 이름과 높이를 적는 레이어를 더한다(OpenMapTiles 의 mountain_peak).
        layers.append({
            "id": "mountain_peak", "type": "symbol", "source": "openmaptiles", "source-layer": "mountain_peak", "minzoom": 9,
            "filter": ["any", [">=", ["zoom"], 12], ["<=", ["get", "rank"], 1]],
            "layout": {
                "icon-image": ["match", ["get", "class"], "volcano", "volcano_11", "mountain_11"],
                "text-anchor": "top", "text-offset": [0, 0.6], "text-size": 11, "text-max-width": 9, "text-optional": True,
                "text-font": ["NotoSans-Regular"],
                "text-field": ["case", ["has", "ele"],
                               ["concat", ["get", "name"], "\n", ["to-string", ["get", "ele"]], " m"], ["get", "name"]],
            },
            "paint": {"text-color": "#7a5c3a", "text-halo-blur": 0.5, "text-halo-color": "#ffffff", "text-halo-width": 1},
        })
style["layers"] = layers
json.dump(style, open(os.path.join(out, "style.json"), "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))

for a, b in (("ofm.json", "sprite.json"), ("ofm.png", "sprite.png"), ("ofm@2x.json", "sprite@2x.json"), ("ofm@2x.png", "sprite@2x.png")):
    shutil.copy(os.path.join(src, a), os.path.join(out, b))

total = 0
for name, dst in (("Noto Sans Regular", "NotoSans-Regular"), ("Noto Sans Bold", "NotoSans-Bold")):
    d = os.path.join(out, "fonts", dst)
    os.makedirs(d)
    for f in os.listdir(os.path.join(src, "fonts", name)):
        if local(int(f.split("-")[0])):
            continue
        shutil.copy(os.path.join(src, "fonts", name, f), os.path.join(d, f))
        total += os.path.getsize(os.path.join(d, f))
print(len(layers), "layers, fonts", total, "bytes")
