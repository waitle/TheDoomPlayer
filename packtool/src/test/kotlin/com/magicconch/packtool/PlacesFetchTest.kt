package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlaceStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlacesFetchTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `사용 중이고 국내 위경도가 있는 민방위 대피시설만 담는다`() {
        val raw = tmp.newFolder("raw")
        File(raw, "civil-defense.csv").writeText(
            """
            운영상태,해제일자,시설명,도로명전체주소,소재지전체주소,시설위치(지상/지하),최대수용인원,위도(EPSG4326),경도(EPSG4326)
            사용중,,"학교 지하2,3층",,서울시 지번 주소,지하,"1,200",37.55,126.98
            사용중지,2025-01-01,해제 시설,서울시 도로 주소,,지하,100,37.55,126.98
            일시중지,,일시중지 시설,서울시 도로 주소,,지하,100,37.55,126.98
            사용중,2025-01-01,해제일 있는 시설,서울시 도로 주소,,지하,100,37.55,126.98
            사용중,,좌표 없는 시설,서울시 도로 주소,,지하,100,,
            사용중,,경도 오류,서울시 도로 주소,,지하,100,37.55,0
            """.trimIndent(),
            charset("MS949"),
        )

        placesFetch(Args(listOf("--dir", tmp.root.path, "--only", "civil-defense", "--date", "2026-11-30")))

        val file = File(tmp.root, "places-2026-11-30.placepack")
        PlaceStore(BundledSQLiteDriver().open(file.path)).use { store ->
            assertEquals(1L, store.info.count)
            val place = store.nearest(37.55, 126.98, PlaceFormat.SHELTER).single().place
            assertEquals("학교 지하2,3층", place.name)
            assertEquals("서울시 지번 주소", place.address)
            assertEquals("민방위 대피시설 · 지하 · 수용 1200명", place.note)
        }
    }
}
