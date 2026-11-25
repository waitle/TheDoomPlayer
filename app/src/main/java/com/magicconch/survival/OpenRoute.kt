package com.magicconch.survival

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.magicconch.survival.ranging.RadarManager

/** 알림을 누르면 그 알림을 낸 도구·화면이 바로 열리게 하는 인텐트. */
object OpenRoute {
    private val ROOM = Regex("^mesh/room/[0-9a-f]{1,64}$")

    /** 알림이 여는 화면. 내보낸 액티비티라 다른 앱도 보낼 수 있으므로 여기 있는 화면만 연다. */
    private val NOTIFY_ROUTES = setOf("map", "transfer", "tool/beacon", "tool/mesh", "tool/satellite", "tool/walkie", "tool/supplies")

    fun isNotifyRoute(route: String?): Boolean = route != null && (route in NOTIFY_ROUTES || ROOM.matches(route))

    /**
     * 시스템은 엑스트라를 빼고 인텐트가 같으면 같은 PendingIntent 로 보고 엑스트라를 덮어쓴다.
     * 화면마다 액션을 달리 둬서 여러 알림이 떠 있어도 각자 제 화면을 연다.
     */
    fun pending(ctx: Context, route: String): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).setAction("${ctx.packageName}.open/$route")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(RadarManager.EXTRA_OPEN, route),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
