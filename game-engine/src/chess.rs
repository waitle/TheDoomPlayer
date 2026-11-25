//! 체스 컴퓨터의 탐색. 규칙과 수의 순서는 Kotlin 의 `ChessPos`·`ChessAi` 와 똑같아야 한다
//! (같은 국면·같은 뿌리 수 순서면 같은 수를 고른다). 탐색 중에는 힙을 쓰지 않는다.

pub const MATE: i32 = 1_000_000;
const VALUE: [i32; 7] = [0, 100, 320, 330, 500, 900, 0];
const ENDGAME: i32 = 1300;
const MOP_UP: i32 = 400;

const PAWN: i32 = 1;
const KNIGHT: i32 = 2;
const BISHOP: i32 = 3;
const ROOK: i32 = 4;
const QUEEN: i32 = 5;
const KING: i32 = 6;

const CASTLE_WK: i32 = 1;
const CASTLE_WQ: i32 = 2;
const CASTLE_BK: i32 = 4;
const CASTLE_BQ: i32 = 8;

/// (파일 변화, 랭크 변화). 0..4 는 직선, 4..8 은 대각선. 순서가 수의 순서를 정한다.
const DIRS: [(i32, i32); 8] = [(1, 0), (-1, 0), (0, 1), (0, -1), (1, 1), (1, -1), (-1, 1), (-1, -1)];
const KNIGHT_DELTAS: [(i32, i32); 8] = [(1, 2), (2, 1), (2, -1), (1, -2), (-1, -2), (-2, -1), (-2, 1), (-1, 2)];
const PROMOTIONS: [u8; 4] = [5, 4, 3, 2];

#[derive(Clone, Copy, PartialEq, Eq, Default, Debug)]
pub struct Move {
    pub from: u8,
    pub to: u8,
    pub promo: u8,
}

/// 칸 번호는 a1 = 0, h8 = 63. 기물은 백이 양수, 흑이 음수. `ep` 는 없으면 -1.
#[derive(Clone, Copy)]
pub struct Pos {
    pub board: [i8; 64],
    pub white: bool,
    pub castling: i32,
    pub ep: i32,
    pub halfmove: i32,
}

pub struct MoveList {
    pub m: [Move; 256],
    pub n: usize,
}

impl MoveList {
    pub fn new() -> Self {
        MoveList { m: [Move::default(); 256], n: 0 }
    }

    #[inline]
    fn push(&mut self, from: usize, to: usize, promo: u8) {
        if self.n < self.m.len() {
            self.m[self.n] = Move { from: from as u8, to: to as u8, promo };
            self.n += 1;
        }
    }

    pub fn as_slice(&self) -> &[Move] {
        &self.m[..self.n]
    }
}

#[inline]
fn at(sq: usize, df: i32, dr: i32) -> Option<usize> {
    let f = (sq % 8) as i32 + df;
    let r = (sq / 8) as i32 + dr;
    if (0..8).contains(&f) && (0..8).contains(&r) { Some((r * 8 + f) as usize) } else { None }
}

fn attacked(board: &[i8; 64], sq: usize, by_white: bool) -> bool {
    let sign: i32 = if by_white { 1 } else { -1 };
    for &(df, dr) in &KNIGHT_DELTAS {
        if let Some(t) = at(sq, df, dr) {
            if board[t] as i32 == sign * KNIGHT { return true; }
        }
    }
    for &(df, dr) in &DIRS {
        if let Some(t) = at(sq, df, dr) {
            if board[t] as i32 == sign * KING { return true; }
        }
    }
    // 백 폰은 위로 공격하므로 공격받는 칸의 한 줄 아래에 있다.
    let pawn_rank = (sq / 8) as i32 - sign;
    if (0..8).contains(&pawn_rank) {
        let file = sq % 8;
        let base = pawn_rank as usize * 8 + file;
        if file > 0 && board[base - 1] as i32 == sign * PAWN { return true; }
        if file < 7 && board[base + 1] as i32 == sign * PAWN { return true; }
    }
    for (dir, &(df, dr)) in DIRS.iter().enumerate() {
        let mut cur = sq;
        while let Some(t) = at(cur, df, dr) {
            cur = t;
            let p = board[t] as i32;
            if p == 0 { continue; }
            if p * sign > 0 {
                let kind = p.abs();
                if kind == QUEEN || kind == if dir < 4 { ROOK } else { BISHOP } { return true; }
            }
            break;
        }
    }
    false
}

/// 칸에서 움직이거나 그 칸이 잡히면 잃는 캐슬링 권리를 뺀 마스크.
#[inline]
fn castle_keep(sq: usize) -> i32 {
    match sq {
        0 => 15 & !CASTLE_WQ,
        4 => 15 & !(CASTLE_WK | CASTLE_WQ),
        7 => 15 & !CASTLE_WK,
        56 => 15 & !CASTLE_BQ,
        60 => 15 & !(CASTLE_BK | CASTLE_BQ),
        63 => 15 & !CASTLE_BK,
        _ => 15,
    }
}

impl Pos {
    fn king_sq(&self, sign: i32) -> i32 {
        self.board.iter().position(|&p| p as i32 == sign * KING).map_or(-1, |i| i as i32)
    }

    pub fn in_check(&self, white: bool) -> bool {
        let king = self.king_sq(if white { 1 } else { -1 });
        king >= 0 && attacked(&self.board, king as usize, !white)
    }

    fn pawn_moves(&self, sq: usize, sign: i32, out: &mut MoveList) {
        let step = 8 * sign;
        let one = sq as i32 + step;
        if !(0..64).contains(&one) { return; }
        let one = one as usize;
        let add = |to: usize, out: &mut MoveList| {
            if to / 8 == 0 || to / 8 == 7 {
                for &p in &PROMOTIONS { out.push(sq, to, p); }
            } else {
                out.push(sq, to, 0);
            }
        };
        if self.board[one] == 0 {
            add(one, out);
            let start_rank = if sign > 0 { 1 } else { 6 };
            if sq / 8 == start_rank {
                let two = (one as i32 + step) as usize;
                if self.board[two] == 0 { out.push(sq, two, 0); }
            }
        }
        let file = sq % 8;
        if file > 0 && ((self.board[one - 1] as i32) * sign < 0 || one as i32 - 1 == self.ep) { add(one - 1, out); }
        if file < 7 && ((self.board[one + 1] as i32) * sign < 0 || one as i32 + 1 == self.ep) { add(one + 1, out); }
    }

    fn castle_moves(&self, sq: usize, sign: i32, out: &mut MoveList) {
        let home: usize = if sign > 0 { 4 } else { 60 };
        let by_white = sign < 0;
        if sq != home || attacked(&self.board, home, by_white) { return; }
        let rook = (sign * ROOK) as i8;
        let king_side = if sign > 0 { CASTLE_WK } else { CASTLE_BK };
        let queen_side = if sign > 0 { CASTLE_WQ } else { CASTLE_BQ };
        let b = &self.board;
        if self.castling & king_side != 0 && b[home + 3] == rook && b[home + 1] == 0 && b[home + 2] == 0
            && !attacked(b, home + 1, by_white) && !attacked(b, home + 2, by_white)
        {
            out.push(home, home + 2, 0);
        }
        if self.castling & queen_side != 0 && b[home - 4] == rook && b[home - 1] == 0 && b[home - 2] == 0
            && b[home - 3] == 0 && !attacked(b, home - 1, by_white) && !attacked(b, home - 2, by_white)
        {
            out.push(home, home - 2, 0);
        }
    }

    fn pseudo_moves(&self, out: &mut MoveList) {
        let sign: i32 = if self.white { 1 } else { -1 };
        for sq in 0..64usize {
            let p = self.board[sq] as i32 * sign;
            if p <= 0 { continue; }
            match p {
                PAWN => self.pawn_moves(sq, sign, out),
                KNIGHT => {
                    for &(df, dr) in &KNIGHT_DELTAS {
                        if let Some(t) = at(sq, df, dr) {
                            if self.board[t] as i32 * sign <= 0 { out.push(sq, t, 0); }
                        }
                    }
                }
                KING => {
                    for &(df, dr) in &DIRS {
                        if let Some(t) = at(sq, df, dr) {
                            if self.board[t] as i32 * sign <= 0 { out.push(sq, t, 0); }
                        }
                    }
                    self.castle_moves(sq, sign, out);
                }
                _ => {
                    let dirs = match p {
                        ROOK => 0..4,
                        BISHOP => 4..8,
                        _ => 0..8,
                    };
                    for dir in dirs {
                        let (df, dr) = DIRS[dir];
                        let mut cur = sq;
                        while let Some(t) = at(cur, df, dr) {
                            cur = t;
                            let target = self.board[t] as i32 * sign;
                            if target > 0 { break; }
                            out.push(sq, t, 0);
                            if target < 0 { break; }
                        }
                    }
                }
            }
        }
    }

    /// `b` 에 `m` 을 두었을 때 둔 쪽 킹이 공격받지 않는지. 끝나면 `b` 를 되돌린다.
    fn leaves_king_safe(&self, b: &mut [i8; 64], m: Move, sign: i32, king: i32) -> bool {
        let (from, to) = (m.from as usize, m.to as usize);
        let moving = b[from];
        let taken = b[to];
        let kind = (moving as i32).abs();
        let ep_sq: i32 = if kind == PAWN && to as i32 == self.ep { to as i32 - 8 * sign } else { -1 };
        let ep_pawn = if ep_sq >= 0 { b[ep_sq as usize] } else { 0 };
        // 캐슬링한 룩은 킹 옆에서 같은 줄의 공격을 막으므로 함께 옮긴다.
        let castle = kind == KING && (to as i32 - from as i32).abs() == 2;
        let (rook_from, rook_to) = if !castle { (0, 0) } else if to > from { (to + 1, to - 1) } else { (to - 2, to + 1) };
        if ep_sq >= 0 { b[ep_sq as usize] = 0; }
        b[from] = 0;
        b[to] = moving;
        if castle {
            b[rook_to] = b[rook_from];
            b[rook_from] = 0;
        }
        let king_sq = if kind == KING { to as i32 } else { king };
        let safe = king_sq < 0 || !attacked(b, king_sq as usize, sign < 0);
        if castle {
            b[rook_from] = b[rook_to];
            b[rook_to] = 0;
        }
        b[to] = taken;
        b[from] = moving;
        if ep_sq >= 0 { b[ep_sq as usize] = ep_pawn; }
        safe
    }

    pub fn legal_moves(&self, out: &mut MoveList) {
        out.n = 0;
        self.pseudo_moves(out);
        let mut scratch = self.board;
        let sign = if self.white { 1 } else { -1 };
        let king = self.king_sq(sign);
        let mut kept = 0;
        for i in 0..out.n {
            let m = out.m[i];
            if self.leaves_king_safe(&mut scratch, m, sign, king) {
                out.m[kept] = m;
                kept += 1;
            }
        }
        out.n = kept;
    }

    pub fn apply(&self, m: Move) -> Pos {
        let mut b = self.board;
        let (from, to) = (m.from as usize, m.to as usize);
        let moving = b[from];
        let kind = (moving as i32).abs();
        let sign: i32 = if moving > 0 { 1 } else { -1 };
        let ep_take = kind == PAWN && to as i32 == self.ep;
        let capture = b[to] != 0 || ep_take;
        if ep_take { b[(to as i32 - 8 * sign) as usize] = 0; }
        b[from] = 0;
        b[to] = if m.promo != 0 { (sign * m.promo as i32) as i8 } else { moving };
        if kind == KING && (to as i32 - from as i32).abs() == 2 {
            let (rook_from, rook_to) = if to > from { (to + 1, to - 1) } else { (to - 2, to + 1) };
            b[rook_to] = b[rook_from];
            b[rook_from] = 0;
        }
        let next_ep = if kind == PAWN && (to as i32 - from as i32).abs() == 16 { (from + to) as i32 / 2 } else { -1 };
        Pos {
            board: b,
            white: !self.white,
            castling: self.castling & castle_keep(from) & castle_keep(to),
            ep: next_ep,
            halfmove: if kind == PAWN || capture { 0 } else { self.halfmove + 1 },
        }
    }
}

/// 칸의 중앙 가까운 정도(0~6).
#[inline]
fn center(sq: usize) -> i32 {
    let f = (sq % 8) as i32;
    let r = (sq / 8) as i32;
    f.min(7 - f) + r.min(7 - r)
}

#[inline]
fn capture_gain(pos: &Pos, m: Move) -> i32 {
    VALUE[(pos.board[m.to as usize] as i32).unsigned_abs() as usize] * 10
        - VALUE[(pos.board[m.from as usize] as i32).unsigned_abs() as usize]
        + VALUE[m.promo as usize]
}

/// 점수가 큰 수부터. 같은 점수는 원래 순서를 지킨다(Kotlin 의 sortedByDescending 과 같다).
fn sort_by_gain(pos: &Pos, moves: &mut [Move]) {
    let mut keys = [0i32; 256];
    for (i, m) in moves.iter().enumerate() { keys[i] = capture_gain(pos, *m); }
    for i in 1..moves.len() {
        let (m, k) = (moves[i], keys[i]);
        let mut j = i;
        while j > 0 && keys[j - 1] < k {
            moves[j] = moves[j - 1];
            keys[j] = keys[j - 1];
            j -= 1;
        }
        moves[j] = m;
        keys[j] = k;
    }
}

fn evaluate(pos: &Pos) -> i32 {
    let mut score = 0;
    let mut officers = 0;
    let mut white_king = 0usize;
    let mut black_king = 0usize;
    for sq in 0..64usize {
        let p = pos.board[sq] as i32;
        if p == 0 { continue; }
        let kind = p.abs();
        if kind == KING {
            if p > 0 { white_king = sq } else { black_king = sq }
            continue;
        }
        if kind != PAWN { officers += VALUE[kind as usize]; }
        let rank = (sq / 8) as i32;
        let positional = match kind {
            PAWN => (if p > 0 { rank - 1 } else { 6 - rank }) * 6 + center(sq),
            KNIGHT | BISHOP => center(sq) * 4,
            _ => center(sq),
        };
        score += (VALUE[kind as usize] + positional) * if p > 0 { 1 } else { -1 };
    }
    let endgame = officers <= ENDGAME;
    score += (center(white_king) - center(black_king)) * if endgame { 3 } else { -3 };
    if endgame && score.abs() >= MOP_UP {
        let loser_king = if score > 0 { black_king } else { white_king };
        let distance = ((white_king % 8) as i32 - (black_king % 8) as i32).abs()
            + ((white_king / 8) as i32 - (black_king / 8) as i32).abs();
        let push = (6 - center(loser_king)) * 10 + (14 - distance) * 4;
        score += if score > 0 { push } else { -push };
    }
    if pos.white { score } else { -score }
}

struct Search<'a> {
    max_nodes: i32,
    nodes: i32,
    aborted: bool,
    stop: &'a mut dyn FnMut() -> bool,
}

impl Search<'_> {
    fn tick(&mut self) -> bool {
        if self.aborted { return true; }
        self.nodes += 1;
        if self.nodes > self.max_nodes || (self.nodes & 1023 == 0 && (self.stop)()) { self.aborted = true; }
        self.aborted
    }

    fn negamax(&mut self, pos: &Pos, depth: i32, alpha_in: i32, beta: i32, ply: i32) -> i32 {
        if self.tick() { return 0; }
        if pos.halfmove >= 100 { return 0; }
        let mut moves = MoveList::new();
        pos.legal_moves(&mut moves);
        if moves.n == 0 { return if pos.in_check(pos.white) { -MATE + ply } else { 0 }; }
        if depth <= 0 { return self.quiesce(pos, &moves, alpha_in, beta, 4); }
        let mut alpha = alpha_in;
        let n = moves.n;
        sort_by_gain(pos, &mut moves.m[..n]);
        for i in 0..n {
            let score = -self.negamax(&pos.apply(moves.m[i]), depth - 1, -beta, -alpha, ply + 1);
            if self.aborted { return 0; }
            if score >= beta { return score; }
            if score > alpha { alpha = score; }
        }
        alpha
    }

    /// 잡는 수만 끝까지 따라가, 탐색 끝에서 기물을 공짜로 잃는 착각을 줄인다.
    fn quiesce(&mut self, pos: &Pos, moves: &MoveList, alpha_in: i32, beta: i32, left: i32) -> i32 {
        let stand = evaluate(pos);
        if stand >= beta || left == 0 { return stand; }
        let mut alpha = alpha_in.max(stand);
        let mut captures = [Move::default(); 256];
        let mut n = 0;
        for &m in moves.as_slice() {
            if pos.board[m.to as usize] != 0 || m.promo != 0 {
                captures[n] = m;
                n += 1;
            }
        }
        sort_by_gain(pos, &mut captures[..n]);
        let mut replies = MoveList::new();
        for &m in &captures[..n] {
            if self.tick() { return 0; }
            let next = pos.apply(m);
            next.legal_moves(&mut replies);
            let score = -self.quiesce(&next, &replies, -beta, -alpha, left - 1);
            if self.aborted { return 0; }
            if score >= beta { return score; }
            if score > alpha { alpha = score; }
        }
        alpha
    }
}

/// 깊이를 늘려 가며 `roots` 중 가장 좋은 수의 번호를 돌려준다. `roots` 는 호출한 쪽이 이미 섞고 정렬한 순서다.
/// `drawn[i]` 가 참인 수는 이미 나온 국면으로 돌아가므로 무승부(0점)로 친다.
pub fn best_root(pos: &Pos, roots: &[Move], drawn: &[bool], depth: i32, max_nodes: i32, stop: &mut dyn FnMut() -> bool) -> usize {
    let mut search = Search { max_nodes, nodes: 0, aborted: false, stop };
    let mut best = 0usize;
    for d in 1..=depth {
        let mut alpha = -MATE * 2;
        let mut best_at: Option<usize> = None;
        for k in 0..roots.len() {
            // 지난 깊이의 최선을 먼저, 나머지는 원래 순서로.
            let i = if k == 0 { best } else if k - 1 < best { k - 1 } else { k };
            let score = if drawn.get(i).copied().unwrap_or(false) {
                0
            } else {
                -search.negamax(&pos.apply(roots[i]), d - 1, -MATE * 2, -alpha, 1)
            };
            if search.aborted { break; }
            if best_at.is_none() || score > alpha {
                alpha = score;
                best_at = Some(i);
            }
        }
        if search.aborted { break; }
        match best_at {
            Some(i) => best = i,
            None => break,
        }
    }
    best
}

#[cfg(test)]
mod tests {
    use super::*;

    fn from_fen(fen: &str) -> Pos {
        let f: Vec<&str> = fen.split(' ').collect();
        let mut board = [0i8; 64];
        for (i, row) in f[0].split('/').enumerate() {
            let mut file = 0;
            for ch in row.chars() {
                if let Some(d) = ch.to_digit(10) {
                    file += d as usize;
                } else {
                    let kind = " pnbrqk".find(ch.to_ascii_lowercase()).unwrap() as i8;
                    board[(7 - i) * 8 + file] = if ch.is_uppercase() { kind } else { -kind };
                    file += 1;
                }
            }
        }
        let mut castling = 0;
        for ch in f[2].chars() {
            castling |= match ch {
                'K' => 1,
                'Q' => 2,
                'k' => 4,
                'q' => 8,
                _ => 0,
            };
        }
        let ep = if f[3] == "-" {
            -1
        } else {
            let b = f[3].as_bytes();
            (b[1] - b'1') as i32 * 8 + (b[0] - b'a') as i32
        };
        Pos { board, white: f[1] == "w", castling, ep, halfmove: f[4].parse().unwrap() }
    }

    fn perft(pos: &Pos, depth: u32) -> u64 {
        let mut moves = MoveList::new();
        pos.legal_moves(&mut moves);
        if depth == 1 { return moves.n as u64; }
        moves.as_slice().iter().map(|&m| perft(&pos.apply(m), depth - 1)).sum()
    }

    #[test]
    fn perft_matches_known_counts() {
        let start = from_fen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
        assert_eq!(perft(&start, 4), 197_281);
        let kiwipete = from_fen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1");
        assert_eq!(perft(&kiwipete, 3), 97_862);
        let ep_pins = from_fen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1");
        assert_eq!(perft(&ep_pins, 4), 43_238);
        let promos = from_fen("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1");
        assert_eq!(perft(&promos, 3), 9_467);
    }

    #[test]
    fn finds_mate_in_one() {
        let pos = from_fen("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1");
        let mut moves = MoveList::new();
        pos.legal_moves(&mut moves);
        let best = best_root(&pos, moves.as_slice(), &[], 2, 150_000, &mut || false);
        assert_eq!(moves.m[best], Move { from: 0, to: 56, promo: 0 });
    }
}
