package com.magicconch.survival.tools

import androidx.annotation.StringRes
import com.magicconch.survival.R

/** [key] 는 체크 상태 저장에 쓰이는 값이라 언어와 무관하게 그대로 두고, 화면에는 [res] 만 보인다. [supply] 는 이어 볼 물품 프리셋 이름. */
internal class CheckItem(val key: String, @StringRes val res: Int, @StringRes val supply: Int? = null)

internal class CheckList(val key: String, @StringRes val titleRes: Int, val items: List<CheckItem>)

internal val MORE_CHECKLISTS: List<CheckList> = listOf(
    CheckList("차량 비상 키트", R.string.ck_list_car, listOf(
        CheckItem("담요·여벌 방한복·장갑", R.string.ck_car_1, R.string.tl_sup_p_blanket),
        CheckItem("물과 상하지 않는 간식", R.string.ck_car_2, R.string.tl_sup_p_water),
        CheckItem("손전등 + 여분 건전지", R.string.ck_car_3, R.string.tl_sup_p_flashlight),
        CheckItem("차량 충전기·케이블, 보조배터리", R.string.ck_car_4, R.string.tl_sup_p_powerbank),
        CheckItem("구급상자", R.string.ck_car_5, R.string.tl_sup_p_firstaid),
        CheckItem("안전삼각대와 불꽃신호기", R.string.ck_car_6),
        CheckItem("점프 케이블 또는 점프 스타터", R.string.ck_car_7),
        CheckItem("타이어 수리 키트·공기 주입기", R.string.ck_car_8),
        CheckItem("비상 탈출 망치", R.string.ck_car_9),
        CheckItem("차량용 소화기", R.string.ck_car_10),
        CheckItem("겨울: 스노체인·삽·모래·성에 제거기", R.string.ck_car_11),
        CheckItem("밝은 색 천·호루라기", R.string.ck_car_12, R.string.tl_sup_p_whistle),
        CheckItem("연료 절반 이상 유지", R.string.ck_car_13),
        CheckItem("종이 지도, 보험·긴급출동 연락처", R.string.ck_car_14),
    )),
    CheckList("가족 대피 계획", R.string.ck_list_family, listOf(
        CheckItem("만날 곳 두 곳 정하기", R.string.ck_family_1),
        CheckItem("가까운 대피소와 가는 길 두 가지", R.string.ck_family_2),
        CheckItem("통신이 끊겼을 때 연락 방법", R.string.ck_family_3),
        CheckItem("가족 연락처를 종이에", R.string.ck_family_4),
        CheckItem("누가 누구를 데리고 나올지", R.string.ck_family_5),
        CheckItem("가스·전기·수도 잠그는 법", R.string.ck_family_6),
        CheckItem("비상 배낭 위치", R.string.ck_family_7),
        CheckItem("복용약·처방전·의료 정보 카드", R.string.ck_family_8, R.string.tl_sup_p_meds),
        CheckItem("신분증·보험·통장 사본", R.string.ck_family_9),
        CheckItem("학교·직장·요양시설 인계 방식", R.string.ck_family_10),
        CheckItem("가족 휴대폰에 앱·지도·메시 친구", R.string.ck_family_11),
        CheckItem("1년에 한 번 걸어서 연습", R.string.ck_family_12),
    )),
    CheckList("겨울 산행", R.string.ck_list_winter, listOf(
        CheckItem("기상 특보·입산 통제·일몰 확인", R.string.ck_winter_1),
        CheckItem("경로·귀환 시각 알리고 귀환 확인", R.string.ck_winter_2),
        CheckItem("아이젠·스패츠·스틱", R.string.ck_winter_3),
        CheckItem("보온 3겹", R.string.ck_winter_4),
        CheckItem("여벌 장갑·양말·모자·넥워머", R.string.ck_winter_5),
        CheckItem("헤드랜턴 + 여분 건전지", R.string.ck_winter_6, R.string.tl_sup_p_flashlight),
        CheckItem("보온병과 고열량 행동식", R.string.ck_winter_7),
        CheckItem("은박 담요 또는 비비색, 핫팩", R.string.ck_winter_8, R.string.tl_sup_p_blanket),
        CheckItem("보조배터리와 휴대폰은 안주머니", R.string.ck_winter_9, R.string.tl_sup_p_powerbank),
        CheckItem("선글라스·고글, 자외선 차단제", R.string.ck_winter_10),
        CheckItem("구급약·테이프·호루라기", R.string.ck_winter_11, R.string.tl_sup_p_firstaid),
        CheckItem("오프라인 지도, 종이 지도와 나침반", R.string.ck_winter_12),
    )),
)

enum class StockState { NONE, IN_STOCK, LOW }

object ChecklistLogic {
    /** 물품 기록에서 [presetName] 과 이어지는 물품. 프리셋으로 넣은 물품은 그 언어의 프리셋 이름을 그대로 쓴다. */
    fun stock(supplies: List<Supply>, presetName: String): Supply? = SupplyLogic.findByName(supplies, presetName)

    fun state(s: Supply?, now: Long = System.currentTimeMillis(), days: Long = SupplyLogic.EXPIRING_DAYS): StockState = when {
        s == null || s.qty <= 0.0 -> StockState.NONE
        SupplyLogic.isLow(s) || SupplyLogic.isExpiring(s, now, days) -> StockState.LOW
        else -> StockState.IN_STOCK
    }

    /** 물품 기록에 수량이 있는 항목의 키. 부족·임박이어도 갖고는 있으므로 넣는다. */
    fun stockedKeys(items: List<Pair<String, String?>>, supplies: List<Supply>, now: Long = System.currentTimeMillis()): Set<String> =
        items.filter { (_, name) -> name != null && state(stock(supplies, name), now) != StockState.NONE }.map { it.first }.toSet()
}
