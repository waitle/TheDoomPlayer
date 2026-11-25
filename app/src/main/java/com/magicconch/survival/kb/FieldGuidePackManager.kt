package com.magicconch.survival.kb

import android.content.Context
import androidx.sqlite.SQLiteConnection
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.kb.guide.FieldGuideFormat
import com.magicconch.survival.kb.guide.FieldGuideInfo
import com.magicconch.survival.kb.guide.FieldGuideStore
import com.magicconch.survival.kb.guide.GuidePhotoCredit
import com.magicconch.survival.kb.guide.GuideSpecies
import com.magicconch.survival.kb.guide.GuideVectors
import com.magicconch.survival.kb.guide.SpeciesPhotoCredit
import kotlinx.coroutines.CoroutineScope

/**
 * 도감 팩(.fieldguide). 독버섯·식용 식물·독초·뱀·위험 동물·매듭과 사진(약 180MB)을 담는다. 설정 › 자료 팩에서 받고 지운다.
 * 서버 규격은 약 사진 팩과 같다(docs/FIELD_GUIDE.md).
 */
class FieldGuidePackManager(ctx: Context, prefs: Prefs, scope: CoroutineScope) : DrugDownloadPack<FieldGuideStore>(
    ctx, prefs, scope,
    Spec(
        name = "current", extension = FieldGuideFormat.EXTENSION, manifest = "manifest.json", formatVersion = FieldGuideFormat.VERSION, downloadKey = "fieldguide_dl",
        strings = Strings(R.string.fg_dl_title, R.string.fg_latest, R.string.dg_img_no_space, R.string.fg_offline, R.string.fg_failed, R.string.fg_done, R.string.fg_bad),
        folder = "fieldguide", base = BASE,
    ),
) {
    override fun openStore(conn: SQLiteConnection) = FieldGuideStore(conn)
    override fun installedOf(store: FieldGuideStore) = Installed(store.info.dataDate, store.info.species)

    /** 팩 정보(종·사진 수). 팩이 없으면 null. */
    suspend fun details(): FieldGuideInfo? = read { it.info }

    /** [cat] 분류의 종(null 이면 전부). 팩이 없으면 빈 목록. */
    suspend fun species(cat: String? = null): List<GuideSpecies> = read { it.species(cat) }.orEmpty()

    /** 사진 바이트. 팩이나 사진이 없으면 null. */
    suspend fun photo(speciesKey: String, idx: Int): ByteArray? = read { it.photo(speciesKey, idx) }

    /** 사진 출처(라이선스·저작자·원본 주소). */
    suspend fun credits(speciesKey: String): List<GuidePhotoCredit> = read { it.credits(speciesKey) }.orEmpty()

    /** 모든 사진의 출처(설정 › 정보). 팩이 없으면 빈 목록. */
    suspend fun allCredits(): List<SpeciesPhotoCredit> = read { it.allCredits() }.orEmpty()

    private var vecCache: Pair<Installed, GuideVectors?>? = null

    /** 사진 검색 벡터(팩에 들었을 때). 팩이 바뀔 때까지 한 번만 읽는다. */
    suspend fun vectors(): GuideVectors? {
        val now = info.value ?: return null
        vecCache?.let { (k, v) -> if (k == now) return v }
        val v = read { it.vectors() }
        vecCache = now to v
        return v
    }

    companion object {
        const val BASE = "https://doomplayer.devset.uk/fieldguide/v1"
    }
}
