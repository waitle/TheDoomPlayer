//! 중국 장기 컴퓨터의 탐색. 규칙·수의 순서·평가는 Kotlin 의 `Xiangqi` 와, 탐색은 `NestBot.choose` 와 똑같아야 한다.
//! 9×10 점, 칸 번호는 행*9+열. 기물: 1 궁 2 사 3 상 4 마 5 차 6 포 7 병 (0번 자리 +, 1번 자리 -).

pub const ONGOING: i32 = -2;
pub const DRAW: i32 = -1;
const C: i32 = 9;
const R: i32 = 10;
const MAX_PLY: i32 = 300;
const VALUE: [i32; 8] = [0, 0, 20, 20, 40, 90, 45, 10];
const ORTHO: [(i32, i32); 4] = [(-1, 0), (1, 0), (0, -1), (0, 1)];
const DIAG: [(i32, i32); 4] = [(-1, -1), (-1, 1), (1, -1), (1, 1)];
const ELEPHANT: [(i32, i32); 4] = [(-2, -2), (-2, 2), (2, -2), (2, 2)];
const HORSE: [(i32, i32); 8] = [(-2, -1), (-2, 1), (2, -1), (2, 1), (-1, -2), (1, -2), (-1, 2), (1, 2)];

pub type Cells = [i8; 90];

#[derive(Clone, Copy)]
pub struct State {
    pub cells: Cells,
    pub turn: i32,
    pub ply: i32,
    pub result: i32,
}

/// 마지막으로 기물을 잡은 뒤 지나온 국면. 탐색 경로를 따라 쌓았다가 되돌린다.
pub type Hist = Vec<(Cells, i32)>;

struct Moves {
    m: [(u8, u8); 192],
    n: usize,
}

impl Moves {
    fn new() -> Self {
        Moves { m: [(0, 0); 192], n: 0 }
    }

    #[inline]
    fn push(&mut self, f: usize, t: usize) {
        if self.n < self.m.len() {
            self.m[self.n] = (f as u8, t as u8);
            self.n += 1;
        }
    }
}

#[inline]
fn side_of(v: i8) -> i32 {
    if v > 0 { 0 } else { 1 }
}

#[inline]
fn on_board(r: i32, c: i32) -> bool {
    (0..R).contains(&r) && (0..C).contains(&c)
}

#[inline]
fn in_palace(side: i32, r: i32, c: i32) -> bool {
    (3..=5).contains(&c) && if side == 0 { (7..=9).contains(&r) } else { (0..=2).contains(&r) }
}

/// 규칙상 갈 수 있는 곳(자기 궁이 위험한지는 따로 거른다).
fn pseudo(b: &Cells, side: i32, out: &mut Moves) {
    out.n = 0;
    let add = |out: &mut Moves, f: usize, r: i32, c: i32| {
        if !on_board(r, c) { return; }
        let t = (r * C + c) as usize;
        if b[t] != 0 && side_of(b[t]) == side { return; }
        out.push(f, t);
    };
    for f in 0..90usize {
        let v = b[f];
        if v == 0 || side_of(v) != side { continue; }
        let r = f as i32 / C;
        let c = f as i32 % C;
        match (v as i32).abs() {
            1 => {
                for &(dr, dc) in &ORTHO {
                    if in_palace(side, r + dr, c + dc) { add(out, f, r + dr, c + dc); }
                }
            }
            2 => {
                for &(dr, dc) in &DIAG {
                    if in_palace(side, r + dr, c + dc) { add(out, f, r + dr, c + dc); }
                }
            }
            3 => {
                for &(dr, dc) in &ELEPHANT {
                    let nr = r + dr;
                    let nc = c + dc;
                    let own_half = if side == 0 { nr >= 5 } else { nr <= 4 };
                    if on_board(nr, nc) && own_half && b[((r + dr / 2) * C + c + dc / 2) as usize] == 0 { add(out, f, nr, nc); }
                }
            }
            4 => {
                for &(dr, dc) in &HORSE {
                    let lr = r + if dr.abs() == 2 { dr / 2 } else { 0 };
                    let lc = c + if dc.abs() == 2 { dc / 2 } else { 0 };
                    if on_board(r + dr, c + dc) && b[(lr * C + lc) as usize] == 0 { add(out, f, r + dr, c + dc); }
                }
            }
            5 | 6 => {
                let cannon = v == 6 || v == -6;
                for &(dr, dc) in &ORTHO {
                    let mut nr = r + dr;
                    let mut nc = c + dc;
                    let mut screen = false;
                    while on_board(nr, nc) {
                        let t = b[(nr * C + nc) as usize];
                        if !cannon {
                            add(out, f, nr, nc);
                            if t != 0 { break; }
                        } else if !screen {
                            if t == 0 { add(out, f, nr, nc) } else { screen = true }
                        } else if t != 0 {
                            if side_of(t) != side { out.push(f, (nr * C + nc) as usize); }
                            break;
                        }
                        nr += dr;
                        nc += dc;
                    }
                }
            }
            7 => {
                let fwd = if side == 0 { -1 } else { 1 };
                add(out, f, r + fwd, c);
                let crossed = if side == 0 { r <= 4 } else { r >= 5 };
                if crossed {
                    add(out, f, r, c - 1);
                    add(out, f, r, c + 1);
                }
            }
            _ => {}
        }
    }
}

fn general_sq(b: &Cells, side: i32) -> i32 {
    let g: i8 = if side == 0 { 1 } else { -1 };
    b.iter().position(|&v| v == g).map_or(-1, |i| i as i32)
}

/// 궁이 있는 `g` 를 `by` 쪽 기물이 잡을 수 있는지. 궁에서 거꾸로 훑는다(잡을 수 있는 것은 차·포·마·병뿐).
fn attacked(b: &Cells, g: i32, by: i32) -> bool {
    let sign: i32 = if by == 0 { 1 } else { -1 };
    let gr = g / C;
    let gc = g % C;
    for &(dr, dc) in &ORTHO {
        let mut r = gr + dr;
        let mut c = gc + dc;
        let mut seen = 0;
        while on_board(r, c) {
            let v = b[(r * C + c) as usize] as i32;
            if v != 0 {
                if seen == 0 && v == sign * 5 { return true; }
                if seen == 1 && v == sign * 6 { return true; }
                seen += 1;
                if seen == 2 { break; }
            }
            r += dr;
            c += dc;
        }
    }
    for &(dr, dc) in &HORSE {
        let hr = gr - dr;
        let hc = gc - dc;
        if !on_board(hr, hc) || b[(hr * C + hc) as usize] as i32 != sign * 4 { continue; }
        let lr = hr + if dr.abs() == 2 { dr / 2 } else { 0 };
        let lc = hc + if dc.abs() == 2 { dc / 2 } else { 0 };
        if b[(lr * C + lc) as usize] == 0 { return true; }
    }
    let fwd = if by == 0 { -1 } else { 1 };
    let pr = gr - fwd;
    if (0..R).contains(&pr) && b[(pr * C + gc) as usize] as i32 == sign * 7 { return true; }
    if if by == 0 { gr <= 4 } else { gr >= 5 } {
        if gc > 0 && b[(g - 1) as usize] as i32 == sign * 7 { return true; }
        if gc < C - 1 && b[(g + 1) as usize] as i32 == sign * 7 { return true; }
    }
    false
}

fn in_check(b: &Cells, side: i32) -> bool {
    let g = general_sq(b, side);
    if g < 0 { return true; }
    let og = general_sq(b, 1 - side);
    if og >= 0 && og % C == g % C {
        // 두 궁이 같은 줄에서 마주 봄
        let lo = g.min(og) / C;
        let hi = g.max(og) / C;
        if (lo + 1..hi).all(|r| b[(r * C + g % C) as usize] == 0) { return true; }
    }
    attacked(b, g, 1 - side)
}

#[inline]
fn safe_on(b: &mut Cells, side: i32, f: usize, t: usize) -> bool {
    let moved = b[f];
    let taken = b[t];
    b[t] = moved;
    b[f] = 0;
    let ok = !in_check(b, side);
    b[f] = moved;
    b[t] = taken;
    ok
}

fn legal(s: &State, out: &mut Moves) {
    pseudo(&s.cells, s.turn, out);
    let mut scratch = s.cells;
    let mut kept = 0;
    for i in 0..out.n {
        let (f, t) = out.m[i];
        if safe_on(&mut scratch, s.turn, f as usize, t as usize) {
            out.m[kept] = (f, t);
            kept += 1;
        }
    }
    out.n = kept;
}

fn has_legal(cells: &Cells, turn: i32) -> bool {
    let mut moves = Moves::new();
    pseudo(cells, turn, &mut moves);
    let mut scratch = *cells;
    (0..moves.n).any(|i| safe_on(&mut scratch, turn, moves.m[i].0 as usize, moves.m[i].1 as usize))
}

/// 합법 수 `f`→`t` 를 둔다. 돌려주는 두 번째 값은 다음 국면이 볼 기록의 시작 위치다.
/// 기록에 쌓은 것은 호출한 쪽이 `hist.truncate` 로 되돌린다.
fn apply(s: &State, f: usize, t: usize, hist: &mut Hist, base: usize) -> (State, usize) {
    let seat = s.turn;
    let mut b = s.cells;
    // 기물을 잡으면 같은 국면이 다시 올 수 없으므로 기록을 끊는다.
    let next_base = if b[t] != 0 {
        hist.len()
    } else {
        hist.push((s.cells, s.turn));
        base
    };
    b[t] = b[f];
    b[f] = 0;
    let turn = 1 - seat;
    let result = if !has_legal(&b, turn) {
        seat
    } else if b.iter().filter(|&&v| v != 0).count() == 2
        || hist[next_base..].iter().filter(|(c, tn)| *tn == turn && *c == b).count() >= 2
        || s.ply + 1 >= MAX_PLY
    {
        DRAW
    } else {
        ONGOING
    };
    (State { cells: b, turn, ply: s.ply + 1, result }, next_base)
}

fn evaluate(s: &State, seat: i32) -> i32 {
    if s.result != ONGOING {
        return if s.result == seat { 100_000 } else if s.result == DRAW { 0 } else { -100_000 };
    }
    let mut sc = 0;
    for i in 0..90i32 {
        let v = s.cells[i as usize];
        if v == 0 { continue; }
        let a = (v as i32).abs();
        let mut w = VALUE[a as usize];
        if a == 7 {
            let r = i / C;
            if if side_of(v) == 0 { r <= 4 } else { r >= 5 } { w += 10; }
        }
        if a == 4 || a == 5 { w += 3 - (i % C - 4).abs() / 2; }
        sc += if side_of(v) == seat { w } else { -w };
    }
    sc
}

struct Search {
    seat: i32,
    max_nodes: i32,
    nodes: i32,
    hist: Hist,
}

impl Search {
    fn search(&mut self, st: &State, d: i32, alpha0: i32, beta: i32, base: usize) -> i32 {
        // 끝난 판은 남은 깊이만큼 가산해 빨리 이기고 늦게 지는 수를 고른다.
        if st.result != ONGOING {
            let e = evaluate(st, self.seat);
            return e + e.signum() * d;
        }
        if d == 0 { return evaluate(st, self.seat); }
        self.nodes += 1;
        if self.nodes > self.max_nodes { return evaluate(st, self.seat); }
        let maximizing = st.turn == self.seat;
        let mut alpha = alpha0;
        let mut hi = beta;
        let mut best = if maximizing { i32::MIN } else { i32::MAX };
        let mut moves = Moves::new();
        legal(st, &mut moves);
        for i in 0..moves.n {
            let (f, t) = moves.m[i];
            let mark = self.hist.len();
            let (next, next_base) = apply(st, f as usize, t as usize, &mut self.hist, base);
            let v = self.search(&next, d - 1, alpha, hi, next_base);
            self.hist.truncate(mark);
            if maximizing {
                if v > best { best = v; }
                if best > alpha { alpha = best; }
            } else {
                if v < best { best = v; }
                if best < hi { hi = best; }
            }
            if alpha >= hi { break; }
        }
        if best == i32::MIN || best == i32::MAX { evaluate(st, self.seat) } else { best }
    }
}

/// 점수가 가장 높은 수 전부를 원래 순서대로 돌려준다(그중 하나를 고르는 것은 호출한 쪽).
/// `hist` 는 이 국면까지의 기록이고, `s.turn` 이 둘 차례다.
pub fn best_moves(s: &State, hist: Hist, depth: i32, max_nodes: i32) -> Vec<(u8, u8)> {
    let mut out = Vec::new();
    if s.result != ONGOING { return out; }
    let mut search = Search { seat: s.turn, max_nodes, nodes: 0, hist };
    let mut moves = Moves::new();
    legal(s, &mut moves);
    let mut best_score = i32::MIN;
    for i in 0..moves.n {
        let (f, t) = moves.m[i];
        let mark = search.hist.len();
        let (next, next_base) = apply(s, f as usize, t as usize, &mut search.hist, 0);
        let v = search.search(&next, depth - 1, i32::MIN, i32::MAX, next_base);
        search.hist.truncate(mark);
        if v > best_score {
            best_score = v;
            out.clear();
        }
        if v == best_score { out.push((f, t)); }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn initial() -> State {
        let mut b = [0i8; 90];
        let back = [5i8, 4, 3, 2, 1, 2, 3, 4, 5];
        for c in 0..9 {
            b[c] = -back[c];
            b[81 + c] = back[c];
        }
        b[19] = -6;
        b[25] = -6;
        b[64] = 6;
        b[70] = 6;
        for c in (0..9).step_by(2) {
            b[27 + c] = -7;
            b[54 + c] = 7;
        }
        State { cells: b, turn: 0, ply: 0, result: ONGOING }
    }

    #[test]
    fn opening_has_44_moves_and_search_returns_one_of_them() {
        let s = initial();
        let mut moves = Moves::new();
        legal(&s, &mut moves);
        assert_eq!(moves.n, 44);
        let best = best_moves(&s, Vec::new(), 2, 40_000);
        assert!(!best.is_empty());
        assert!(best.iter().all(|m| moves.m[..moves.n].contains(m)));
    }
}
