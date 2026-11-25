"""매듭 그림 원본과 생성기.

    python tools/knots/build.py            # KnotShapes.kt 를 다시 만든다
    python tools/knots/build.py --preview OUT.html   # 미리 보기(교차점 번호·조절점 번호 표시)

그림은 폭 100, 높이 75 칸이다. 줄은 조절점 문자열("x,y x,y@-1 ...")이고 "@L" 은 층(기둥 z 보다 낮으면 기둥 뒤).
pattern 은 교차점마다 먼저 지나는 줄이 위(o)인지 아래(u)인지다. 비우면 줄을 따라 위·아래를 번갈아 맡긴다.
steps 는 단계마다 보이는 조절점 수(여러 줄이면 이어 센 수)다. 마지막 값은 전체 조절점 수여야 한다.
lean=True 면 층 순서로 이미 드러나는 교차점은 다시 그리지 않는다(knot_overs).
줄은 (색, 조절점) 또는 (색, 조절점, 이음)이다. 이음의 "s"·"e" 는 시작·끝이 다른 조각과 이어진다는 뜻이다(동여맨 표시 없음).
"""
import math
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import render as R  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT_KT = os.path.join(ROOT, "app/src/main/java/com/magicconch/survival/tools/KnotShapes.kt")


from knots_data import DATA  # noqa: E402


def knot_overs(k, ropes):
    """교차점마다 위로 가는 줄. lean 이면 아래 줄이 더 낮은 층이라 층 순서만으로 위·아래가 드러나는 교차점은 빼서,
    다시 그린 조각이 옆의 다른 줄을 덮지 않게 한다."""
    ov = R.overs(ropes, k.get("pattern", ""))
    if not k.get("lean"):
        return ov

    def layer(r, s):
        rs = ropes[r]
        return min(rs, key=lambda p: abs(p[4] - s))[2]

    out = []
    for c, (r, s) in ov:
        under = c[3] if (r, s) == c[2] else c[2]
        if layer(under[0], under[1]) < layer(r, s):
            continue
        out.append((c, (r, s)))
    return out


# ---------------- 미리 보기 ----------------
COLORS = ["#E0862B", "#2F7FD8", "#3BA55C"]
DARK = "#2b1d10"
WOOD = "#A0703F"


def _poly(pts):
    return " ".join(f"{p[0]:.2f},{p[1]:.2f}" for p in pts)


def svg(name, k, reveal=None, debug=False):
    ropes = [R.sample(R.parse(r[1])) for r in k["ropes"]]
    ctrl = [R.parse(r[1]) for r in k["ropes"]]
    offs, o = [], 0
    for c in ctrl:
        offs.append(o)
        o += len(c)
    vis = []
    for ri, rs in enumerate(ropes):
        lim = (reveal - 1 - offs[ri]) if reveal is not None else 1e9
        vis.append([p for p in rs if p[3] <= lim + 1e-6])
    overs = knot_overs(k, ropes)
    layers = sorted({p[2] for rs in ropes for p in rs} | {pl[5] for pl in k.get("poles", [])})
    H = k.get("h", 75)
    sz = 420 if debug else 260
    g = [f'<svg viewBox="0 0 100 {H}" width="{sz}" height="{sz * H / 100:.0f}" xmlns="http://www.w3.org/2000/svg" style="background:#f4efe6;margin:3px">']
    if reveal is not None:
        for rs in ropes:
            g.append(f'<polyline points="{_poly(rs)}" fill="none" stroke="#999" stroke-width="1" stroke-dasharray="2 2"/>')

    def piece(ri, seg, color, prev=None):
        if len(seg) < 2:
            return
        g.append(f'<polyline points="{_poly(seg)}" fill="none" stroke="{DARK}" stroke-width="{R.W}" stroke-linecap="butt" stroke-linejoin="round"/>')
        fs = ([prev] if prev else []) + seg
        g.append(f'<polyline points="{_poly(fs)}" fill="none" stroke="{color}" stroke-width="{R.W - 1.8}" stroke-linecap="round" stroke-linejoin="round"/>')
        g.append(f'<polyline points="{_poly(fs)}" fill="none" stroke="#fff" stroke-opacity="0.35" stroke-width="0.9" stroke-linecap="round" stroke-linejoin="round" transform="translate(-0.6,-0.6)"/>')

    for L in layers:
        for pl in k.get("poles", []):
            if pl[5] != L:
                continue
            ax, ay, bx, by, w = pl[:5]
            g.append(f'<line x1="{ax}" y1="{ay}" x2="{bx}" y2="{by}" stroke="{DARK}" stroke-width="{w + 1.6}"/>')
            g.append(f'<line x1="{ax}" y1="{ay}" x2="{bx}" y2="{by}" stroke="{WOOD}" stroke-width="{w}"/>')
        for ri, rs in enumerate(vis):
            col = COLORS[k["ropes"][ri][0]]
            for lay, i0, i1 in R.pieces(rs):
                if lay == L:
                    piece(ri, rs[i0:i1 + 1], col, rs[i0 - 1] if i0 > 0 else None)
        for c, (ri, s) in overs:
            rs = vis[ri]
            seg = [p for p in rs if abs(p[4] - s) <= R.OVER]
            if not seg or seg[0][2] != L:
                continue
            # 아래 줄이 아직 보이지 않으면 다시 그릴 필요가 없지만, 그려도 같은 모양이다.
            piece(ri, seg, COLORS[k["ropes"][ri][0]])
    # 줄 끝(동여맨 끝)
    for ri, rs in enumerate(vis):
        full = ropes[ri]
        if len(rs) < 2:
            continue
        join = k["ropes"][ri][2] if len(k["ropes"][ri]) > 2 else ""
        ends = [] if "s" in join else [rs[:4]]
        if len(rs) == len(full):
            if "e" not in join:
                ends.append(rs[-4:])
        elif reveal is not None:
            a, b = rs[-3], rs[-1]
            dx, dy = b[0] - a[0], b[1] - a[1]
            d = math.hypot(dx, dy) or 1
            dx, dy = dx / d, dy / d
            tip = (b[0] + dx * 5, b[1] + dy * 5)
            l = (b[0] + dx * 1.2 - dy * 3.2, b[1] + dy * 1.2 + dx * 3.2)
            r = (b[0] + dx * 1.2 + dy * 3.2, b[1] + dy * 1.2 - dx * 3.2)
            g.append(f'<polygon points="{_poly([tip, l, r])}" fill="#c62828"/>')
        for e in ends:
            g.append(f'<polyline points="{_poly(e)}" fill="none" stroke="{DARK}" stroke-width="{R.W - 1.8}" stroke-linecap="butt" stroke-opacity="0.55"/>')
    if debug:
        for ci, c in enumerate(R.crossings(ropes)):
            g.append(f'<text x="{c[0] + 2:.1f}" y="{c[1] - 2:.1f}" font-size="3.5" fill="red">{ci}</text>')
        n = 0
        for c in ctrl:
            for p in c:
                g.append(f'<circle cx="{p[0]}" cy="{p[1]}" r="0.7" fill="#000"/><text x="{p[0] + 1}" y="{p[1] + 3}" font-size="2.6" fill="#05a">{n}</text>')
                n += 1
    g.append("</svg>")
    return "".join(g)


def preview(path, only=()):
    h = ["<html><head><meta charset='utf-8'></head><body style='font-family:sans-serif'>"]
    for name, k in DATA.items():
        if only and name not in only:
            continue
        h.append(f"<h3>{name} — crossings {len(R.crossings([R.sample(R.parse(r[1])) for r in k['ropes']]))}</h3><div>")
        h.append(svg(name, k, debug=True))
        h.append(svg(name, k))
        for st in sorted(set(k["steps"]) - {k["steps"][-1]}):
            h.append(svg(name, k, reveal=st))
        h.append("</div>")
    h.append("</body></html>")
    with open(path, "w", encoding="utf-8") as f:
        f.write("".join(h))


# ---------------- Kotlin ----------------
def kotlin():
    L = [
        "package com.magicconch.survival.tools",
        "",
        "// tools/knots/build.py 가 만든 파일. 손으로 고치지 말고 tools/knots/knots_data.py 를 고친 뒤 다시 만든다.",
        "",
        "internal val KNOT_SHAPES: Map<String, KnotShape> = mapOf(",
    ]
    for name, k in DATA.items():
        ropes = [R.sample(R.parse(r[1])) for r in k["ropes"]]
        total = sum(len(R.parse(r[1])) for r in k["ropes"])
        assert k["steps"][-1] == total, f"{name}: steps 마지막 {k['steps'][-1]} != 조절점 {total}"
        assert all(a <= b for a, b in zip(k["steps"], k["steps"][1:])), name
        ov = knot_overs(k, ropes)
        L.append(f'    "{name}" to KnotShape(')
        L.append("        ropes = listOf(")
        for rope in k["ropes"]:
            color, s = rope[0], rope[1]
            join = rope[2] if len(rope) > 2 else ""
            pts = R.parse(s)
            xy = ", ".join(f"{p[0]:.1f}f, {p[1]:.1f}f" for p in pts)
            ly = ", ".join(str(p[2]) for p in pts)
            extra = ("" if "s" not in join else ", joinStart = true") + ("" if "e" not in join else ", joinEnd = true")
            L.append(f"            KnotRope({color}, floatArrayOf({xy}), intArrayOf({ly}){extra}),")
        L.append("        ),")
        if k.get("poles"):
            L.append("        poles = listOf(")
            for pl in k["poles"]:
                L.append(f"            KnotPole({pl[0]:.1f}f, {pl[1]:.1f}f, {pl[2]:.1f}f, {pl[3]:.1f}f, {pl[4]:.1f}f, {pl[5]}),")
            L.append("        ),")
        L.append("        overs = floatArrayOf(" + ", ".join(f"{r}f, {s:.2f}f" for _, (r, s) in ov) + "),")
        L.append("        steps = intArrayOf(" + ", ".join(str(s) for s in k["steps"]) + "),")
        if k.get("h", 75) != 75:
            L.append(f"        height = {k['h']}f,")
        L.append("    ),")
    L.append(")")
    L.append("")
    with open(OUT_KT, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(L))


if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[1] == "--preview":
        preview(sys.argv[2], sys.argv[3:])
    else:
        kotlin()
