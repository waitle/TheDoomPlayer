//! 15×15 오목 컴퓨터의 칸 점수 계산. Kotlin 의 `Gomoku.cellScore`·`moveScore`·`GomokuAi` 와 같은 값을 낸다.

pub const SIZE: i32 = 15;
pub const CELLS: usize = 225;
const DIRS: [(i32, i32); 4] = [(1, 0), (0, 1), (1, 1), (1, -1)];
const ATTACK: [i64; 5] = [1, 10, 120, 1_500, 10_000_000];
const DEFEND: [i64; 5] = [1, 8, 100, 1_200, 1_000_000];
const LOOKAHEAD_WIDTH: usize = 8;

pub const EASY: i32 = 0;
pub const HARD: i32 = 2;

pub type Board = [i8; CELLS];

#[inline]
fn inside(x: i32, y: i32) -> bool {
    (0..SIZE).contains(&x) && (0..SIZE).contains(&y)
}

/// 칸을 지나는 모든 다섯 칸 창의 점수. 상대 돌이 없는 창은 공격, 내 돌이 없는 창은 수비 점수가 된다.
fn cell_score(b: &Board, i: usize, me: i8) -> i64 {
    let mut score = 0i64;
    let x = i as i32 % SIZE;
    let y = i as i32 / SIZE;
    for &(dx, dy) in &DIRS {
        for back in 0..5 {
            let sx = x - dx * back;
            let sy = y - dy * back;
            if !inside(sx, sy) || !inside(sx + dx * 4, sy + dy * 4) { continue; }
            let mut mine = 0usize;
            let mut theirs = 0usize;
            for n in 0..5 {
                let c = b[((sy + dy * n) * SIZE + sx + dx * n) as usize];
                if c == me { mine += 1 } else if c == -me { theirs += 1 }
            }
            if theirs == 0 { score += ATTACK[mine]; }
            if mine == 0 { score += DEFEND[theirs]; }
        }
    }
    score
}

/// `i` 를 지나는 다섯 칸 창 중 한 칸만 채우면 다섯이 되는 창의 수. 빈 칸이 모두 같으면 1 이다.
fn completions(b: &Board, i: usize, me: i8, dx: i32, dy: i32) -> i32 {
    let mut first = -1i32;
    let mut count = 0;
    for back in 0..5 {
        let sx = i as i32 % SIZE - dx * back;
        let sy = i as i32 / SIZE - dy * back;
        if !inside(sx, sy) || !inside(sx + dx * 4, sy + dy * 4) { continue; }
        let mut mine = 0;
        let mut hole = -1i32;
        for n in 0..5 {
            let at = (sy + dy * n) * SIZE + sx + dx * n;
            let c = b[at as usize];
            if c == me { mine += 1 } else if c == 0 { hole = at } else { mine = -9 }
        }
        if mine == 4 && hole != first {
            if count == 0 { first = hole; }
            count += 1;
        }
    }
    count
}

fn makes_open_four(b: &mut Board, i: usize, me: i8, dx: i32, dy: i32) -> bool {
    for step in -4..=4 {
        let x = i as i32 % SIZE + dx * step;
        let y = i as i32 / SIZE + dy * step;
        if step == 0 || !inside(x, y) { continue; }
        let at = (y * SIZE + x) as usize;
        if b[at] != 0 { continue; }
        b[at] = me;
        let open = completions(b, i, me, dx, dy) >= 2;
        b[at] = 0;
        if open { return true; }
    }
    false
}

/// `i` 에 `me` 를 두면 생기는 위협의 점수. 열린 넷·겹친 넷·넷과 셋은 사실상 승리이고, 쌍삼과 열린 셋이 그다음이다.
fn threat_score(b: &mut Board, i: usize, me: i8) -> i64 {
    b[i] = me;
    let mut open_fours = 0;
    let mut fours = 0;
    let mut threes = 0;
    for &(dx, dy) in &DIRS {
        let done = completions(b, i, me, dx, dy);
        if done >= 2 {
            open_fours += 1;
        } else if done == 1 {
            fours += 1;
        } else if makes_open_four(b, i, me, dx, dy) {
            threes += 1;
        }
    }
    b[i] = 0;
    if open_fours > 0 || fours >= 2 || (fours == 1 && threes > 0) {
        400_000
    } else if threes >= 2 {
        80_000
    } else if threes == 1 {
        3_000
    } else {
        0
    }
}

fn move_score(b: &mut Board, i: usize, me: i8) -> i64 {
    cell_score(b, i, me) + threat_score(b, i, me) + threat_score(b, i, -me) * 9 / 10
}

/// 빈 칸이고 두 칸 안쪽에 돌이 있는지.
fn is_candidate(b: &Board, i: usize) -> bool {
    if b[i] != 0 { return false; }
    let x = i as i32 % SIZE;
    let y = i as i32 / SIZE;
    for dy in -2..=2 {
        for dx in -2..=2 {
            if inside(x + dx, y + dy) && b[((y + dy) * SIZE + x + dx) as usize] != 0 { return true; }
        }
    }
    false
}

fn lookahead(b: &mut Board, tops: &[u8], me: i8) -> u8 {
    // 한 수로 이기거나 상대의 다섯을 막아야 하면 바로 둔다.
    let first = tops[0];
    if cell_score(b, first as usize, me) >= 1_000_000 { return first; }
    let mut best = first;
    let mut best_value = i64::MIN;
    for &c in tops {
        let own = move_score(b, c as usize, me);
        b[c as usize] = me;
        let mut reply = i64::MIN;
        for i in 0..CELLS {
            if is_candidate(b, i) { reply = reply.max(move_score(b, i, -me)); }
        }
        if reply == i64::MIN { reply = 0; }
        b[c as usize] = 0;
        let value = own - reply * 4 / 5;
        if value > best_value {
            best_value = value;
            best = c;
        }
    }
    best
}

/// `cands` (호출한 쪽이 섞어 둔 후보)를 점수가 높은 순으로 `out` 에 담는다. 같은 점수는 받은 순서를 지킨다.
/// 쉬움은 창 점수만 보고, 어려움은 상대 응수까지 본 수를 맨 앞으로 옮긴다.
pub fn rank(b: &mut Board, me: i8, cands: &[u8], level: i32, out: &mut [u8]) {
    let n = cands.len();
    let mut keys = [0i64; CELLS];
    for (i, &c) in cands.iter().enumerate() {
        let k = if level == EASY { cell_score(b, c as usize, me) } else { move_score(b, c as usize, me) };
        let mut j = i;
        while j > 0 && keys[j - 1] < k {
            out[j] = out[j - 1];
            keys[j] = keys[j - 1];
            j -= 1;
        }
        out[j] = c;
        keys[j] = k;
    }
    if level == HARD && n > 0 {
        let pick = lookahead(b, &out[..n.min(LOOKAHEAD_WIDTH)], me);
        let at = out[..n].iter().position(|&c| c == pick).unwrap_or(0);
        out[..=at].rotate_right(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn completes_five_and_blocks_five() {
        let mut b = [0i8; CELLS];
        for x in 3..7 {
            b[7 * 15 + x] = 1;
        }
        b[6 * 15 + 3] = -1;
        let cands: Vec<u8> = (0..CELLS).filter(|&i| is_candidate(&b, i)).map(|i| i as u8).collect();
        let mut out = [0u8; CELLS];
        rank(&mut b, 1, &cands, 1, &mut out);
        assert!(out[0] == 7 * 15 + 2 || out[0] == 7 * 15 + 7);
        rank(&mut b, -1, &cands, 2, &mut out);
        assert!(out[0] == 7 * 15 + 2 || out[0] == 7 * 15 + 7);
    }
}
