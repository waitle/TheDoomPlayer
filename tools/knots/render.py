"""매듭 그림의 기하 계산. 앱의 KnotArt.kt 와 같은 방법을 쓴다(미리 보기와 앱 그림이 같아야 한다).

줄은 조절점을 지나는 Catmull-Rom 곡선이다. 곡선을 짧게 잘라 그린 순서대로 겹치고,
두 줄이 엇갈리는 곳(교차점)은 위로 가는 줄의 그 부분을 맨 나중에 한 번 더 그려 위·아래를 나타낸다.
조절점의 "@L" 은 층이다. 기둥(z)보다 낮은 층의 줄은 기둥 뒤로 지나간다.
"""
import math

W = 5.0          # 줄 굵기(그림 폭 100 기준)
STEP = 0.6       # 곡선 표본 간격
PIECE = 6.0      # 한 번에 그리는 조각 길이
OVER = 4.5       # 교차점에서 다시 그리는 반지름(줄 길이)


def parse(s):
    pts = []
    for tok in s.split():
        layer = 0
        if "@" in tok:
            tok, l = tok.split("@")
            layer = int(l)
        v = [float(a) for a in tok.split(",")]
        pts.append((v[0], v[1], layer, v[2] if len(v) > 2 else 0.0))
    return pts


def sample(pts):
    """[(x, y, layer, ctrl, s)] — ctrl 는 조절점 번호(실수), s 는 줄을 따라 잰 길이."""
    out = []
    n = len(pts)
    for i in range(n - 1):
        p0 = pts[i - 1] if i > 0 else pts[i]
        p1, p2 = pts[i], pts[i + 1]
        p3 = pts[i + 2] if i + 2 < n else pts[i + 1]
        d = math.hypot(p2[0] - p1[0], p2[1] - p1[1])
        k = max(2, math.ceil(d / STEP))
        for j in range(k):
            t = j / k
            t2, t3 = t * t, t * t * t
            x = 0.5 * ((2 * p1[0]) + (-p0[0] + p2[0]) * t + (2 * p0[0] - 5 * p1[0] + 4 * p2[0] - p3[0]) * t2 + (-p0[0] + 3 * p1[0] - 3 * p2[0] + p3[0]) * t3)
            y = 0.5 * ((2 * p1[1]) + (-p0[1] + p2[1]) * t + (2 * p0[1] - 5 * p1[1] + 4 * p2[1] - p3[1]) * t2 + (-p0[1] + 3 * p1[1] - 3 * p2[1] + p3[1]) * t3)
            out.append([x, y, p1[2] if t < 0.5 else p2[2], i + t, 0.0, p1[3] + (p2[3] - p1[3]) * t])
    last = pts[-1]
    out.append([last[0], last[1], last[2], n - 1.0, 0.0, last[3]])
    for i in range(1, len(out)):
        out[i][4] = out[i - 1][4] + math.hypot(out[i][0] - out[i - 1][0], out[i][1] - out[i - 1][1])
    return out


def _hit(a, b, c, d):
    r = (b[0] - a[0], b[1] - a[1])
    s = (d[0] - c[0], d[1] - c[1])
    den = r[0] * s[1] - r[1] * s[0]
    if abs(den) < 1e-9:
        return None
    qp = (c[0] - a[0], c[1] - a[1])
    t = (qp[0] * s[1] - qp[1] * s[0]) / den
    u = (qp[0] * r[1] - qp[1] * r[0]) / den
    if 0 <= t < 1 and 0 <= u < 1:
        return t, u
    return None


def crossings(ropes):
    """교차점 [(x, y, (rope, s), (rope, s))]. 앞의 것이 줄 순서·길이 순으로 먼저 만나는 쪽."""
    found = []
    for ra in range(len(ropes)):
        A = ropes[ra]
        for rb in range(ra, len(ropes)):
            B = ropes[rb]
            for i in range(len(A) - 1):
                j0 = i + 2 if ra == rb else 0
                for j in range(j0, len(B) - 1):
                    h = _hit(A[i], A[i + 1], B[j], B[j + 1])
                    if h is None:
                        continue
                    t, u = h
                    sa = A[i][4] + t * (A[i + 1][4] - A[i][4])
                    sb = B[j][4] + u * (B[j + 1][4] - B[j][4])
                    if ra == rb and abs(sa - sb) < W * 2:
                        continue
                    x = A[i][0] + t * (A[i + 1][0] - A[i][0])
                    y = A[i][1] + t * (A[i + 1][1] - A[i][1])
                    za = A[i][5] + t * (A[i + 1][5] - A[i][5])
                    zb = B[j][5] + u * (B[j + 1][5] - B[j][5])
                    found.append((x, y, (ra, sa), (rb, sb), za - zb, za, zb))
    found.sort(key=lambda c: (c[2][0], c[2][1]))
    return found


def overs(ropes, pattern):
    """교차점마다 위로 가는 줄 (rope, s). pattern 의 o/u 는 먼저 만나는 줄이 위/아래. 없으면 줄을 따라 번갈아."""
    cs = crossings(ropes)
    enc = []
    for k, c in enumerate(cs):
        enc.append((c[2][0], c[2][1], k, 0))
        enc.append((c[3][0], c[3][1], k, 1))
    enc.sort()
    first_over = {}
    if pattern.startswith("z"):
        for k, c in enumerate(cs):
            first_over[k] = c[4] > 0
        for k, ch in enumerate(pattern[2:]):
            if k < len(cs) and ch in "ou":
                first_over[k] = ch == "o"
    elif pattern:
        for k, ch in enumerate(pattern):
            if k < len(cs) and ch in "ou":
                first_over[k] = ch == "o"
    expect, rope = True, -1
    for r, s, k, side in enc:
        if r != rope:
            rope, expect = r, True
        if k not in first_over:
            # side 0 이 먼저 만나는 줄
            first_over[k] = expect if side == 0 else not expect
        over_here = first_over[k] if side == 0 else not first_over[k]
        expect = not over_here
    res = []
    for k, c in enumerate(cs):
        res.append((c, c[2] if first_over[k] else c[3]))
    return res


def pieces(rs):
    """[(layer, i0, i1)] — 층이 같고 길이가 PIECE 쯤인 조각. 이웃 조각은 경계 표본 하나를 함께 쓴다."""
    out = []
    if len(rs) < 2:
        return out
    start, acc = 0, 0.0
    for i in range(1, len(rs)):
        acc += math.hypot(rs[i][0] - rs[i - 1][0], rs[i][1] - rs[i - 1][1])
        if rs[i][2] != rs[start][2] or acc >= PIECE or i == len(rs) - 1:
            out.append((rs[start][2], start, i))
            start, acc = i, 0.0
    return out


def P(*xy):
    """(x, y) 또는 (x, y, layer) 묶음을 조절점 문자열로."""
    out = []
    for p in xy:
        s = f"{p[0]:.1f},{p[1]:.1f}"
        if len(p) > 3:
            s += f",{p[3]:.2f}"
        if len(p) > 2 and p[2]:
            s += f"@{p[2]}"
        out.append(s)
    return " ".join(out)


def curve(f, t0, t1, n, sx, sy, ox, oy):
    return [(ox + sx * f(t0 + (t1 - t0) * i / n)[0], oy + sy * f(t0 + (t1 - t0) * i / n)[1]) for i in range(n + 1)]


