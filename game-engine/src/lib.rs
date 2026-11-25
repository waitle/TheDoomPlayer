//! 게임 컴퓨터의 탐색을 맡는 네이티브 모듈. 규칙과 화면은 Kotlin 에 있고, 여기는 국면을 받아 수를 고르기만 한다.
//! Kotlin 쪽 창구는 `com.magicconch.survival.game.GameEngine` 이다.

pub mod chess;
pub mod gomoku;
pub mod xiangqi;

use jni_sys::{jboolean, jbyte, jbyteArray, jclass, jint, jintArray, jobject, JNIEnv};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

/// 길이가 `out` 과 정확히 같을 때만 읽는다.
unsafe fn read_ints(env: *mut JNIEnv, arr: jintArray, out: &mut [jint]) -> bool {
    if arr.is_null() || (**env).GetArrayLength.unwrap()(env, arr) != out.len() as jint { return false; }
    (**env).GetIntArrayRegion.unwrap()(env, arr, 0, out.len() as jint, out.as_mut_ptr());
    true
}

/// null 이면 빈 목록. `limit` 보다 길면 None.
unsafe fn read_all(env: *mut JNIEnv, arr: jintArray, limit: usize) -> Option<Vec<jint>> {
    if arr.is_null() { return Some(Vec::new()); }
    let n = (**env).GetArrayLength.unwrap()(env, arr);
    if n < 0 || n as usize > limit { return None; }
    let mut v = vec![0; n as usize];
    if n > 0 { (**env).GetIntArrayRegion.unwrap()(env, arr, 0, n, v.as_mut_ptr()); }
    Some(v)
}

/// 가장 좋은 뿌리 수의 번호. 입력이 잘못되었으면 -1.
/// `roots` 는 from | to<<8 | promo<<16, `drawn` 은 비었거나 뿌리 수마다 0/1.
/// `stop` 은 null 이거나 `boolean stopped()` 를 가진 객체로, 1024 노드마다 물어본다.
#[no_mangle]
pub unsafe extern "system" fn Java_com_magicconch_survival_game_GameEngine_chessSearch(
    env: *mut JNIEnv, _class: jclass, board: jintArray, white: jboolean, castling: jint, ep: jint, halfmove: jint,
    roots: jintArray, drawn: jintArray, depth: jint, max_nodes: jint, stop: jobject,
) -> jint {
    let mut cells = [0 as jint; 64];
    if !read_ints(env, board, &mut cells) { return -1; }
    let (Some(roots), Some(drawn)) = (read_all(env, roots, 256), read_all(env, drawn, 256)) else { return -1 };
    if roots.is_empty() || cells.iter().any(|v| !(-6..=6).contains(v)) || !(-1..64).contains(&ep) { return -1; }
    let mut pos = chess::Pos { board: [0; 64], white: white != 0, castling: castling & 15, ep, halfmove };
    for (i, v) in cells.iter().enumerate() {
        pos.board[i] = *v as i8;
    }
    let mut moves = Vec::with_capacity(roots.len());
    for r in &roots {
        let m = chess::Move { from: (r & 0xff) as u8, to: (r >> 8 & 0xff) as u8, promo: (r >> 16 & 0xff) as u8 };
        if m.from > 63 || m.to > 63 || m.promo > 5 || pos.board[m.from as usize] == 0 { return -1; }
        moves.push(m);
    }
    let drawn: Vec<bool> = drawn.iter().map(|v| *v != 0).collect();
    let stopped = if stop.is_null() {
        ptr::null_mut()
    } else {
        let class = (**env).GetObjectClass.unwrap()(env, stop);
        (**env).GetMethodID.unwrap()(env, class, c"stopped".as_ptr(), c"()Z".as_ptr())
    };
    if !stop.is_null() && stopped.is_null() {
        (**env).ExceptionClear.unwrap()(env);
        return -1;
    }
    let mut ask = || {
        if stopped.is_null() { return false; }
        let yes = (**env).CallBooleanMethod.unwrap()(env, stop, stopped) != 0;
        if (**env).ExceptionCheck.unwrap()(env) != 0 {
            (**env).ExceptionClear.unwrap()(env);
            return true;
        }
        yes
    };
    catch_unwind(AssertUnwindSafe(|| chess::best_root(&pos, &moves, &drawn, depth, max_nodes, &mut ask) as jint)).unwrap_or(-1)
}

/// 점수가 가장 높은 수 전부를 [from, to, from, to, …] 로. 둘 수가 없으면 빈 배열, 입력이 잘못되었으면 null.
/// `hist` 는 지나온 국면마다 칸 90개와 차례 1개(91개씩)다.
#[no_mangle]
pub unsafe extern "system" fn Java_com_magicconch_survival_game_GameEngine_xiangqiSearch(
    env: *mut JNIEnv, _class: jclass, cells: jintArray, turn: jint, ply: jint, hist: jintArray, depth: jint, max_nodes: jint,
) -> jbyteArray {
    let mut raw = [0 as jint; 90];
    if !read_ints(env, cells, &mut raw) || !(0..=1).contains(&turn) { return ptr::null_mut(); }
    let Some(hist) = read_all(env, hist, 91 * 400) else { return ptr::null_mut() };
    if hist.len() % 91 != 0 || raw.iter().any(|v| !(-7..=7).contains(v)) { return ptr::null_mut(); }
    let narrow = |src: &[jint]| {
        let mut c = [0i8; 90];
        for (i, v) in src.iter().enumerate() {
            c[i] = (*v).clamp(-8, 8) as i8;
        }
        c
    };
    let state = xiangqi::State { cells: narrow(&raw), turn, ply, result: xiangqi::ONGOING };
    let hist: xiangqi::Hist = hist.chunks(91).map(|h| (narrow(&h[..90]), h[90])).collect();
    let Ok(best) = catch_unwind(AssertUnwindSafe(|| xiangqi::best_moves(&state, hist, depth, max_nodes))) else { return ptr::null_mut() };
    let bytes: Vec<jbyte> = best.iter().flat_map(|&(f, t)| [f as jbyte, t as jbyte]).collect();
    let out = (**env).NewByteArray.unwrap()(env, bytes.len() as jint);
    if !out.is_null() && !bytes.is_empty() {
        (**env).SetByteArrayRegion.unwrap()(env, out, 0, bytes.len() as jint, bytes.as_ptr());
    }
    out
}

/// `cands` 를 좋은 순으로 줄 세워 돌려준다. `level` 은 0 쉬움, 1 보통, 2 어려움. 입력이 잘못되었으면 null.
#[no_mangle]
pub unsafe extern "system" fn Java_com_magicconch_survival_game_GameEngine_gomokuRank(
    env: *mut JNIEnv, _class: jclass, board: jintArray, me: jint, cands: jintArray, level: jint,
) -> jintArray {
    let mut raw = [0 as jint; gomoku::CELLS];
    if !read_ints(env, board, &mut raw) || (me != 1 && me != -1) { return ptr::null_mut(); }
    let Some(cands) = read_all(env, cands, gomoku::CELLS) else { return ptr::null_mut() };
    if raw.iter().any(|v| !(-1..=1).contains(v))
        || cands.iter().any(|c| !(0..gomoku::CELLS as jint).contains(c) || raw[*c as usize] != 0)
    {
        return ptr::null_mut();
    }
    let mut b: gomoku::Board = [0; gomoku::CELLS];
    for (i, v) in raw.iter().enumerate() {
        b[i] = *v as i8;
    }
    let cands: Vec<u8> = cands.iter().map(|c| *c as u8).collect();
    let mut ranked = [0u8; gomoku::CELLS];
    if catch_unwind(AssertUnwindSafe(|| gomoku::rank(&mut b, me as i8, &cands, level, &mut ranked))).is_err() {
        return ptr::null_mut();
    }
    let ints: Vec<jint> = ranked[..cands.len()].iter().map(|c| *c as jint).collect();
    let out = (**env).NewIntArray.unwrap()(env, ints.len() as jint);
    if !out.is_null() && !ints.is_empty() {
        (**env).SetIntArrayRegion.unwrap()(env, out, 0, ints.len() as jint, ints.as_ptr());
    }
    out
}
