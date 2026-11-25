package com.magicconch.survival.kb

import android.content.Context
import androidx.sqlite.SQLiteConnection
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.kb.drug.DrugDocFormat
import com.magicconch.survival.kb.drug.DrugDocStore
import com.magicconch.survival.kb.drug.DrugImageFormat
import com.magicconch.survival.kb.drug.DrugImageStore
import com.magicconch.survival.kb.drug.DrugLeaflet
import kotlinx.coroutines.CoroutineScope

/** 약 사진 팩(.drugimg). 서버의 manifest.json 이 가리킨다. */
class DrugImageManager(ctx: Context, prefs: Prefs, scope: CoroutineScope) : DrugDownloadPack<DrugImageStore>(
    ctx, prefs, scope,
    Spec(
        name = "images", extension = DrugImageFormat.EXTENSION, manifest = "manifest.json", formatVersion = DrugImageFormat.VERSION, downloadKey = "drugimg_dl",
        strings = Strings(R.string.dg_img_dl_title, R.string.dg_img_latest, R.string.dg_img_no_space, R.string.dg_img_offline, R.string.dg_img_failed, R.string.dg_img_done, R.string.dg_img_bad),
    ),
) {
    override fun openStore(conn: SQLiteConnection) = DrugImageStore(conn)
    override fun installedOf(store: DrugImageStore) = Installed(store.info.dataDate, store.info.count)

    /** 이 품목의 사진 바이트. 사진 팩이 없거나 사진이 없으면 null. */
    suspend fun image(itemSeq: String): ByteArray? = read { it.image(itemSeq) }
}

/** 전문의약품까지 담은 허가 문서 설명서 팩(.drugdoc). 서버의 docs-manifest.json 이 가리킨다. 앱에 든 e약은요 설명서가 없는 품목을 채운다. */
class DrugDocManager(ctx: Context, prefs: Prefs, scope: CoroutineScope) : DrugDownloadPack<DrugDocStore>(
    ctx, prefs, scope,
    Spec(
        name = "docs", extension = DrugDocFormat.EXTENSION, manifest = "docs-manifest.json", formatVersion = DrugDocFormat.VERSION, downloadKey = "drugdoc_dl",
        strings = Strings(R.string.dg_doc_dl_title, R.string.dg_doc_latest, R.string.dg_img_no_space, R.string.dg_doc_offline, R.string.dg_doc_failed, R.string.dg_doc_done, R.string.dg_doc_bad),
    ),
) {
    override fun openStore(conn: SQLiteConnection) = DrugDocStore(conn)
    override fun installedOf(store: DrugDocStore) = Installed(store.info.dataDate, store.info.count)

    /** 이 품목의 허가 문서 설명서. 팩이 없거나 품목이 없으면 null. */
    suspend fun leaflet(itemSeq: String): DrugLeaflet? = read { it.leaflet(itemSeq) }
}
