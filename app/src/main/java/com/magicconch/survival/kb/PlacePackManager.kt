package com.magicconch.survival.kb

import android.content.Context
import androidx.sqlite.SQLiteConnection
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlaceHit
import com.magicconch.survival.kb.place.PlaceSpot
import com.magicconch.survival.kb.place.PlaceStore
import com.magicconch.survival.kb.place.SpotRef
import kotlinx.coroutines.CoroutineScope

/**
 * 위치 팩(.placepack). 대피소·AED·급수 시설 좌표를 담는다. 따로 받는 메뉴 없이, 오프라인 지도 화면에서 한국 지도를 받거나 고칠 때 서버의 manifest.json 을 보고 함께 받는다.
 * 지도의 대피소·AED·급수 검색과 재난 모드의 자동 표시가 이 팩을 읽는다. 서버 규격은 약 사진 팩과 같다(docs/DRUG_IMAGES.md).
 */
class PlacePackManager(ctx: Context, prefs: Prefs, scope: CoroutineScope) : DrugDownloadPack<PlaceStore>(
    ctx, prefs, scope,
    Spec(
        // 이전 버전이 쓰던 파일 이름(current.placepack)을 그대로 써서, 이미 넣어 둔 팩이 계속 열린다.
        name = "current", extension = PlaceFormat.EXTENSION, manifest = "manifest.json", formatVersion = PlaceFormat.VERSION, downloadKey = "placepack_dl",
        strings = Strings(R.string.pl_dl_title, R.string.pl_latest, R.string.dg_img_no_space, R.string.pl_offline, R.string.pl_failed, R.string.pl_done, R.string.pl_bad),
        folder = "places", base = PLACES_BASE,
    ),
) {
    override fun openStore(conn: SQLiteConnection) = PlaceStore(conn)
    override fun installedOf(store: PlaceStore) = Installed(store.info.dataDate, store.info.count)

    /** [kind] 종류에서 가까운 순으로. 팩이 없으면 빈 목록. */
    suspend fun nearest(lat: Double, lon: Double, kind: String?, limit: Int = 30): List<PlaceHit> =
        read { it.nearest(lat, lon, kind, limit) }.orEmpty()

    /** [nearest] 와 같되 같은 자리의 곳들을 하나로 묶어, 자리 기준으로 가까운 [limit] 곳. */
    suspend fun nearestSpots(
        lat: Double, lon: Double, kind: String?, limit: Int = 30, maxKm: Double = 300.0,
        include: (com.magicconch.survival.kb.place.Place) -> Boolean = { true },
    ): List<PlaceSpot> = read { it.nearestSpots(lat, lon, kind, limit, maxKm, include) }.orEmpty()

    /**
     * ([lat], [lon]) 에서 [km] 안의 [kind] 자리들 가운데 [pick] 이 고른 자리의 이름·주소·설명을, 고른 순서대로. [pick] 은 자리의 좌표만 받는다.
     * 좌표는 메모리 색인에서 보므로 지도를 옮길 때마다 불러도 가볍다.
     * 고르기와 읽기를 한 번에 해서, 그 사이에 팩이 바뀌어 고른 것과 다른 곳을 읽는 일이 없다.
     */
    suspend fun spotsPicked(lat: Double, lon: Double, kind: String, km: Double, pick: (List<SpotRef>) -> List<SpotRef>): List<PlaceSpot> =
        read { it.spotsOf(pick(it.spotRefs(lat, lon, kind, km)), lat, lon) }.orEmpty()

    companion object {
        const val PLACES_BASE = "https://doomplayer.devset.uk/places/v1"
    }
}

/** 위치 팩은 오프라인 지도에 딸려 온다. 어느 지도가 이 자료를 함께 받는지 정한다(지금은 한국 자료뿐). */
object PlaceBundle {
    fun covers(isos: Collection<String>): Boolean = "KR" in isos
}
