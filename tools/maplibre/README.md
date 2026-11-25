# 오프라인 지도 만들기 (MapLibre + PMTiles)

앱은 `.pmtiles`(OpenMapTiles 스키마 벡터 타일, 최대 배율 14) 파일을 MapLibre Native 로 그린다.
지도 파일은 `https://doomplayer.devset.uk/maps/v6/<group>/<name>.pmtiles` 에서,
그 지역의 고도 묶음은 `https://doomplayer.devset.uk/dem/v1/<group>/<name>.hgt.zip` 에서 같이 받는다(`MapManager`, `MapCatalog.kt`).
새 버전은 `/api/v2/catalog` 의 `installed_at`(서버에 올라온 때)이 기기에 받은 때보다 늦은지로 판단한다.

## 지도 파일 (`build_maps.py`)

준비물: Java 21 이상, [Planetiler](https://github.com/onthegomap/planetiler/releases) `planetiler.jar`(0.10.2 로 확인), 디스크 여유.

```bash
python tools/maplibre/build_maps.py --jar planetiler.jar --out maps/v6 --work work
```

- `MapCatalog.kt` 의 경로를 읽어 Geofabrik 발췌본(`https://download.geofabrik.de/<group>/<name>-latest.osm.pbf`)을 받고
  `maps/v6/<group>/<name>.pmtiles` 를 만든다.
- 일부만: `--only kr,kosovo` (카탈로그 id). 이미 있는 파일은 건너뛴다.
- 처음 한 번 해안선·호수·Natural Earth(약 1.4 GB)를 `work/data/sources` 에 받는다.
- 큰 나라(프랑스·독일·미국 권역·인도·인도네시아·일본)는 `--xmx 16g` 이상을 준다.
- 끝에 파일 크기를 `id  바이트L` 로 적어 준다. `MapCatalog.kt` 의 `bytes` 를 그 값으로 맞춘다.

참고 크기: 대한민국 378 MB(생성 약 1분, 20스레드), 코소보 36 MB. 예전 Mapsforge `.map` 보다 1.3~1.5배 크다.

## 고도 묶음 (`build_dem.py`)

준비물: Python 3 뿐이다(표준 라이브러리).

```bash
python tools/maplibre/build_dem.py --out maps/v6 --work work
```

- 지역 테두리(Geofabrik `.poly`)에 걸치는 위경도 1도 칸의 고도(SRTM `.hgt`)를 AWS 공개 지형 자료(skadi)에서 받아
  `maps/v6/<group>/<name>.hgt.zip` 하나로 묶는다. 바다뿐인 칸은 넣지 않는다. 받은 원본은 `work/dem` 에 남겨 다시 쓴다.
- 기본은 3초(약 90 m)로 줄여 담는다. `--arcsec 1` 은 원본 그대로이며 9배 크다.
- 일부만: `--only kr,kosovo`. 이미 있는 묶음은 건너뛴다(다시 만들려면 지운다).
- 앱은 묶음을 받자마자 풀어 음영기복 타일(z8~12)로 바꿔 둔다. 이웃 지역과 겹치는 칸은 한 번만 저장한다.

참고 크기(3초): 대한민국 49칸 33 MB(풀면 141 MB), 코소보 5칸 9 MB.

## 서버에 올리기

지도와 고도 묶음을 같은 `--out` 폴더에 만들면 `<group>/<name>.pmtiles`, `<group>/<name>.hgt.zip` 이 나란히 놓인다.
이 폴더를 서버로 옮겨 `thedoomplayer-server` 의 `ingest` 로 넣는다(서버 저장소 `docs/deployment.md`).

```bash
doomplayer ingest --config /etc/doomplayer/maps.json --dir <옮긴 폴더>
```

지역을 다시 만들어 넣으면 앱의 "업데이트 확인"이 바뀐 지도·고도만 다시 받는다.

## 앱에 넣는 자산 (`build_assets.py`)

스타일·글꼴·기호는 `app/src/main/assets/map/` 에 들어 있다. 다시 만들 때만 쓴다.

```bash
python tools/maplibre/build_assets.py <내려받은 폴더>
```

내려받을 것(OpenFreeMap)은 스크립트 머리말에 적혀 있다. 스크립트가 하는 일:

- OSM Liberty 스타일에서 원격 소스·래스터·3D 건물 레이어를 빼고 글꼴 이름을 앱 자산 이름으로 바꾼다.
  3D 건물 대신 평면 건물(`building`)을 14 이상에서도 이어 그리고, 순위가 낮은 장소(`poi_r7`·`poi_r20`)는 한 단계 일찍 보인다.
- 산봉우리(`mountain_peak`) 이름·높이 레이어를 더한다.
- 한자·한글 음절 글리프는 넣지 않는다(기기 글꼴로 그린다).

지도 소스와 언어·어두운 지도·글자 크기·범례 숨김·지형 음영은 실행 중에 `MapStyle.kt` 가 스타일에 반영한다.

## 라이선스

- 지도 데이터: © OpenStreetMap 기여자 (ODbL)
- 타일 스키마: OpenMapTiles (CC BY 4.0)
- 고도: Terrain Tiles (Mapzen, AWS Open Data) — SRTM 등, [출처 표기](https://github.com/tilezen/joerd/blob/master/docs/attribution.md)
- 스타일: OSM Liberty (BSD, 디자인 CC BY 4.0), 기호: Maki (CC0)
- 글꼴: Noto Sans (OFL)
- 렌더러: MapLibre Native (BSD-2-Clause), 타일 생성: Planetiler (Apache-2.0)
