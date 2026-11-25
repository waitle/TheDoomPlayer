package com.magicconch.survival.tools

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.magicconch.survival.MainActivity
import com.magicconch.survival.ranging.RadarManager

/**
 * 빠른 설정 창의 구조 신호 타일. 앱을 찾아 들어가지 않고 알림 창에서 바로 구조 신호 화면을 연다.
 * 타일이 직접 신호를 켜지는 않는다. 주머니 속에서 잘못 눌려 사이렌이 울리는 일을 막기 위해서다.
 */
class SosTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (SosSignal.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).setAction("$packageName.sos.tile")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(RadarManager.EXTRA_OPEN, SosService.ROUTE)
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 3, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
    }
}
