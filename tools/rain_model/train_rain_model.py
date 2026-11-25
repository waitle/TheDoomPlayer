"""강우 예측 모델(RainModelData.kt)을 만든다.

국내 16개 지점의 시간별 재분석 자료(Open-Meteo archive, 2015–2024)에서 기압 변화량·습도·이슬점 차로
"앞으로 0–1 / 1–3 / 3–6 / 6–12시간 안에 비가 오는가"를 계절별 로지스틱 회귀로 적합한다.
2015–2022 로 적합하고 2023–2024 로 검증한 수치를 함께 내보낸다.

    python tools/rain_model/train_rain_model.py <cache_dir> [--emit app/.../RainModelData.kt] [--report docs/...md]

numpy 만 쓴다. 자료는 <cache_dir> 에 지점별 JSON 으로 받아 두고 다시 쓴다.
"""
import json
import math
import os
import sys
import time
import urllib.request

import numpy as np

SITES = [
    ("seoul", 37.57, 126.97), ("incheon", 37.46, 126.71), ("chuncheon", 37.88, 127.73),
    ("gangneung", 37.75, 128.90), ("daegwallyeong", 37.68, 128.72), ("cheongju", 36.64, 127.44),
    ("daejeon", 36.35, 127.38), ("jeonju", 35.82, 127.15), ("gwangju", 35.16, 126.85),
    ("daegu", 35.87, 128.60), ("busan", 35.18, 129.08), ("jeju", 33.50, 126.53),
    ("andong", 36.57, 128.73), ("mokpo", 34.81, 126.39), ("jirisan", 35.34, 127.73),
    ("seoraksan", 38.12, 128.47),
]
START, END = "2015-01-01", "2024-12-31"
TEST_FROM_YEAR = 2023
WINDOWS = [(0, 1), (1, 3), (3, 6), (6, 12)]  # (a, b]: t+a 초과 t+b 이하 시간에 내린 비
RAIN_MM = 0.2  # 한 시간 강수량이 이 값 이상이면 "비"
SEASONS = ["spring", "summer", "autumn", "winter"]  # 3–5, 6–8, 9–11, 12–2
TIERS = [1, 3, 6]  # 쌓인 기압 기록 길이(시간)별 특징 묶음
ALERT_P = 0.3

VARS = "surface_pressure,temperature_2m,relative_humidity_2m,precipitation"


def fetch(cache, name, lat, lon):
    path = os.path.join(cache, name + ".json")
    if not os.path.isfile(path):
        url = ("https://archive-api.open-meteo.com/v1/archive?latitude=%s&longitude=%s&start_date=%s&end_date=%s"
               "&hourly=%s&timezone=Asia%%2FSeoul" % (lat, lon, START, END, VARS))
        for attempt in range(5):
            try:
                with urllib.request.urlopen(url, timeout=120) as r:
                    body = r.read()
                json.loads(body)["hourly"]
                with open(path, "wb") as f:
                    f.write(body)
                break
            except Exception as e:  # 요청 한도에 걸리면 쉬었다가 다시
                print("retry", name, e, file=sys.stderr)
                time.sleep(20 * (attempt + 1))
        else:
            raise SystemExit("download failed: " + name)
        time.sleep(3)
    with open(path, "rb") as f:
        return json.load(f)["hourly"]


def season_of(month):
    return {3: 0, 4: 0, 5: 0, 6: 1, 7: 1, 8: 1, 9: 2, 10: 2, 11: 2}.get(month, 3)


def dew_depression(t, rh):
    """기온(°C)과 상대습도(%)에서 기온 − 이슬점(°C). Magnus 식."""
    g = np.log(np.clip(rh, 1, 100) / 100.0) + 17.62 * t / (243.12 + t)
    return t - 243.12 * g / (17.62 - g)


def site_rows(h):
    """한 지점의 시간별 자료를 (특징, 표적, 계절, 연도) 로 바꾼다."""
    p = np.array(h["surface_pressure"], dtype=float)
    t = np.array(h["temperature_2m"], dtype=float)
    rh = np.array(h["relative_humidity_2m"], dtype=float)
    pr = np.array(h["precipitation"], dtype=float)
    n = len(p)
    hour = np.array([int(s[11:13]) for s in h["time"]])
    month = np.array([int(s[5:7]) for s in h["time"]])
    year = np.array([int(s[0:4]) for s in h["time"]])
    idx = np.arange(12, n - 12)
    ang = 2 * math.pi * hour[idx] / 24.0
    feats = {
        "sin1": np.sin(ang), "cos1": np.cos(ang), "sin2": np.sin(2 * ang), "cos2": np.cos(2 * ang),
        "d1": p[idx] - p[idx - 1], "d3": p[idx] - p[idx - 3], "d6": p[idx] - p[idx - 6],
        "rh": rh[idx] / 100.0, "dd": dew_depression(t[idx], rh[idx]),
    }
    wet = (pr >= RAIN_MM).astype(float)
    ys = []
    for a, b in WINDOWS:
        y = np.zeros(len(idx))
        for k in range(a + 1, b + 1):
            y = np.maximum(y, wet[idx + k])
        ys.append(y)
    ok = np.isfinite(p[idx]) & np.isfinite(t[idx]) & np.isfinite(rh[idx])
    for k in (1, 3, 6):
        ok &= np.isfinite(p[idx - k])
    for k in range(1, 13):
        ok &= np.isfinite(pr[idx + k])
    season = np.array([season_of(m) for m in month[idx]])
    return {k: v[ok] for k, v in feats.items()}, [y[ok] for y in ys], season[ok], year[idx][ok]


def feature_names(tier, humid):
    names = ["sin1", "cos1", "sin2", "cos2", "d1"]
    if tier >= 3:
        names.append("d3")
    if tier >= 6:
        names.append("d6")
    if humid:
        names += ["rh", "dd"]
    return names


def fit_logistic(x, y, ridge=1e-3):
    """IRLS. x 는 절편 열을 포함한다."""
    w = np.zeros(x.shape[1])
    w[0] = math.log(max(y.mean(), 1e-6) / max(1 - y.mean(), 1e-6))
    for _ in range(30):
        z = np.clip(x @ w, -30, 30)
        mu = 1 / (1 + np.exp(-z))
        s = mu * (1 - mu) + 1e-9
        g = x.T @ (y - mu) - ridge * w
        hess = (x * s[:, None]).T @ x + ridge * np.eye(x.shape[1])
        step = np.linalg.solve(hess, g)
        w += step
        if np.abs(step).max() < 1e-7:
            break
    return w


def auc(y, s):
    order = np.argsort(s, kind="mergesort")
    ranks = np.empty(len(s))
    ranks[order] = np.arange(1, len(s) + 1)
    # 동점은 평균 순위
    ss = s[order]
    i = 0
    while i < len(ss):
        j = i
        while j + 1 < len(ss) and ss[j + 1] == ss[i]:
            j += 1
        if j > i:
            ranks[order[i:j + 1]] = (i + j + 2) / 2.0
        i = j + 1
    pos = y.sum()
    neg = len(y) - pos
    return (ranks[y == 1].sum() - pos * (pos + 1) / 2) / (pos * neg)


def main():
    cache = sys.argv[1]
    emit = sys.argv[sys.argv.index("--emit") + 1] if "--emit" in sys.argv else None
    report = sys.argv[sys.argv.index("--report") + 1] if "--report" in sys.argv else None
    os.makedirs(cache, exist_ok=True)
    feats, ys, seasons, years = {}, [[] for _ in WINDOWS], [], []
    for name, lat, lon in SITES:
        f, y, s, yr = site_rows(fetch(cache, name, lat, lon))
        for k, v in f.items():
            feats.setdefault(k, []).append(v)
        for i in range(len(WINDOWS)):
            ys[i].append(y[i])
        seasons.append(s)
        years.append(yr)
    feats = {k: np.concatenate(v) for k, v in feats.items()}
    ys = [np.concatenate(v) for v in ys]
    seasons = np.concatenate(seasons)
    years = np.concatenate(years)
    train = years < TEST_FROM_YEAR
    test = ~train
    print("rows train %d test %d" % (train.sum(), test.sum()))

    sets = [(tier, humid) for humid in (False, True) for tier in TIERS]
    base = [[0.0] * len(WINDOWS) for _ in SEASONS]
    coef = {}
    stats = {}
    for si in range(len(SEASONS)):
        for wi in range(len(WINDOWS)):
            m_tr = train & (seasons == si)
            m_te = test & (seasons == si)
            y_tr, y_te = ys[wi][m_tr], ys[wi][m_te]
            clim = y_tr.mean()
            base[si][wi] = clim
            bs_ref = np.mean((clim - y_te) ** 2)
            for tier, humid in sets:
                names = feature_names(tier, humid)
                cols = lambda m: np.column_stack([np.ones(m.sum())] + [feats[k][m] for k in names])
                w = fit_logistic(cols(m_tr), y_tr)
                p = 1 / (1 + np.exp(-np.clip(cols(m_te) @ w, -30, 30)))
                bss = 1 - np.mean((p - y_te) ** 2) / bs_ref
                hit = (p >= ALERT_P)
                tp = float((hit & (y_te == 1)).sum())
                pod = tp / max(y_te.sum(), 1)
                far = 1 - tp / hit.sum() if hit.sum() else float("nan")
                coef[(tier, humid, si, wi)] = w
                stats[(tier, humid, si, wi)] = (auc(y_te, p), bss, pod, far, float(y_te.mean()))

    lines = []
    for tier, humid in sets:
        lines.append("")
        lines.append("### 기압 기록 %d시간 이상%s" % (tier, " + 기온·습도" if humid else " (기압만)"))
        lines.append("")
        lines.append("| 계절 | 구간 | 실제 강우 비율 | AUC | BSS | 30%↑ 경보 적중(POD) | 30%↑ 경보 헛경보(FAR) |")
        lines.append("|---|---|---|---|---|---|---|")
        for si, sn in enumerate(["봄", "여름", "가을", "겨울"]):
            for wi, (a, b) in enumerate(WINDOWS):
                a_, bss, pod, far, rate = stats[(tier, humid, si, wi)]
                lines.append("| %s | %d–%d시간 | %.1f%% | %.2f | %+.3f | %.0f%% | %s |" % (
                    sn, a, b, rate * 100, a_, bss, pod * 100, "–" if math.isnan(far) else "%.0f%%" % (far * 100)))
    text = "\n".join(lines)
    print(text)
    if report:
        with open(report, "w", encoding="utf-8") as f:
            f.write(text + "\n")

    if emit:
        out = []
        out.append("package com.magicconch.survival.tools")
        out.append("")
        out.append("// tools/rain_model/train_rain_model.py 가 만든 파일. 손으로 고치지 말고 스크립트를 다시 돌린다.")
        out.append("// 자료: Open-Meteo archive(재분석) 국내 %d개 지점 %s–%s 시간별. 2015–2022 적합, 2023–2024 검증." % (len(SITES), START[:4], END[:4]))
        out.append("internal object RainModelData {")
        out.append("    /** 예측 구간 (a, b]: 지금부터 a시간 뒤 ~ b시간 뒤. */")
        out.append("    val WINDOW_FROM = intArrayOf(%s)" % ", ".join(str(a) for a, _ in WINDOWS))
        out.append("    val WINDOW_TO = intArrayOf(%s)" % ", ".join(str(b) for _, b in WINDOWS))
        out.append("    val TIERS = intArrayOf(%s)" % ", ".join(str(t) for t in TIERS))
        out.append("")
        out.append("    /** [계절][구간] 적합 기간의 실제 강우 비율(기후 평균). 계절: 봄·여름·가을·겨울. */")
        out.append("    val BASE = arrayOf(")
        for si in range(len(SEASONS)):
            out.append("        doubleArrayOf(%s)," % ", ".join("%.4f" % v for v in base[si]))
        out.append("    )")
        for label, table, fmt in (("COEF", coef, "%.5f"), ("SKILL", None, "%.3f")):
            out.append("")
            if label == "COEF":
                out.append("    /**")
                out.append("     * [습도 0/1][기록 단계][계절][구간] 로지스틱 계수. 순서: 절편, sin1, cos1, sin2, cos2, d1, (d3), (d6), (rh, dd).")
                out.append("     * sin/cos 는 현지 시각(시)의 일·반일 주기, dN 은 N시간 기압 변화(hPa), rh 는 습도(0–1), dd 는 기온−이슬점(°C).")
                out.append("     */")
            else:
                out.append("    /** [습도 0/1][기록 단계][계절][구간] 검증 기간 Brier 기술 점수(기후 평균 대비, 0 이하면 기후 평균보다 못함). */")
            out.append("    val %s = arrayOf(" % label)
            for humid in (False, True):
                out.append("        arrayOf(")
                for tier in TIERS:
                    out.append("            arrayOf(")
                    for si in range(len(SEASONS)):
                        if label == "COEF":
                            out.append("                arrayOf(")
                            for wi in range(len(WINDOWS)):
                                out.append("                    doubleArrayOf(%s)," % ", ".join(fmt % v for v in coef[(tier, humid, si, wi)]))
                            out.append("                ),")
                        else:
                            out.append("                doubleArrayOf(%s)," % ", ".join(fmt % stats[(tier, humid, si, wi)][1] for wi in range(len(WINDOWS))))
                    out.append("            ),")
                out.append("        ),")
            out.append("    )")
        out.append("}")
        with open(emit, "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(out) + "\n")


if __name__ == "__main__":
    main()
