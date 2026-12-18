package com.magicconch.survival.map

import androidx.annotation.StringRes
import com.magicconch.survival.R
import com.magicconch.survival.kb.place.PlaceFormat

/**
 * 재난 대피소의 종류. 위치 팩은 종류를 따로 적지 않고 설명(note) 앞머리에 공공 데이터 이름을 남기므로 그것으로 가른다
 * (민방위 대피시설, 지진 옥외대피소, 이재민 임시주거시설, 지진해일 긴급대피장소).
 * 선언 순서가 한 자리에 여러 종류가 있을 때 보이는 순서다.
 */
enum class ShelterType(val emoji: String, @StringRes val labelRes: Int) {
    TSUNAMI("🌊", R.string.sh_tsunami),
    QUAKE("🏃", R.string.sh_quake),
    CIVIL_DEFENSE("🛡️", R.string.sh_civil_defense),
    DISPLACED("🏠", R.string.sh_displaced),
    OTHER("🛡️", R.string.lg_evac);

    companion object {
        fun matching(query: String, label: (ShelterType) -> String): ShelterType? {
            fun key(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
            val q = key(query)
            if (q.isEmpty()) return null
            return entries.firstOrNull { it != OTHER && key(label(it)) == q } ?: when (q) {
                "민방위", "민방위대피소" -> CIVIL_DEFENSE
                "지진옥외대피소", "옥외대피소" -> QUAKE
                "지진해일긴급대피장소", "쓰나미대피소", "지진해일대피소" -> TSUNAMI
                "임시주거시설", "이재민임시주거시설" -> DISPLACED
                else -> null
            }
        }

        fun of(note: String): ShelterType = when {
            note.startsWith(PlaceFormat.CIVIL_DEFENSE_SHELTER_NOTE) -> CIVIL_DEFENSE
            "해일" in note -> TSUNAMI
            "지진" in note -> QUAKE
            "이재민" in note || "임시주거" in note -> DISPLACED
            else -> OTHER
        }
    }
}
