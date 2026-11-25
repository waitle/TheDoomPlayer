package com.magicconch.survival.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.ranging.RadarManager

/** 위젯에 올리는 도구. 위급할 때 앱을 뒤지지 않고 바로 열어야 하는 화면만 고른다. */
object QuickTools {
    data class Tool(val route: String, val cell: Int, val labelView: Int, val label: Int)

    val all = listOf(
        Tool("tool/sos", R.id.widget_sos, R.id.widget_sos_label, R.string.tool_sos),
        Tool("locate", R.id.widget_locate, R.id.widget_locate_label, R.string.hm_locate_action),
        Tool("tool/compass", R.id.widget_compass, R.id.widget_compass_label, R.string.tool_compass),
        Tool("tool/cpr", R.id.widget_cpr, R.id.widget_cpr_label, R.string.tool_cpr),
    )

    /** MainActivity 는 내보낸 액티비티라 다른 앱도 경로를 보낼 수 있으므로, 위젯에 있는 화면만 받는다. */
    fun isRoute(route: String?): Boolean = all.any { it.route == route }
}

/** 홈 화면(런처)에 두는 빠른 도구 위젯. 화면을 여는 버튼뿐이라 주기 갱신을 하지 않아 배터리를 쓰지 않는다. */
class QuickToolsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    companion object {
        /** 놓여 있는 위젯을 다시 그린다. 앱 언어를 바꾼 뒤에 불러야 글자가 따라온다. */
        fun refresh(context: Context) {
            // 위젯을 지원하지 않는 기기에서는 null 이다.
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickToolsWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context))
        }

        private fun views(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_tools)
            QuickTools.all.forEach { views.setOnClickPendingIntent(it.cell, openTool(context, it.route)) }
            // 휴대폰 언어를 따를 때는 레이아웃의 @string 을 런처가 그때그때 읽으므로 손대지 않는다.
            // 그래서 휴대폰 언어 변경 방송을 받으려고 앱을 깨울 필요가 없다. 앱에서 언어를 따로 골랐을 때만 덮어쓴다.
            val pref = Prefs(context).language
            if (pref == AppLocale.SYSTEM || pref.isBlank()) return views
            val res = AppLocale.wrap(context, pref).resources
            // 레이아웃 방향은 런처 언어를 따르므로, 앱 언어와 좌우가 다르면 칸 순서가 글자와 어긋난다.
            views.setInt(android.R.id.background, "setLayoutDirection", res.configuration.layoutDirection)
            QuickTools.all.forEach { t ->
                val label = res.getString(t.label)
                views.setTextViewText(t.labelView, label)
                views.setContentDescription(t.cell, label)
            }
            return views
        }

        private fun openTool(context: Context, route: String): PendingIntent {
            // PendingIntent 는 extra 를 구분하지 않는다. action 이 같으면 도구끼리, 또는 레이더·라디오 알림과 같은 것으로 합쳐져 엉뚱한 화면이 열린다.
            val intent = Intent(context, MainActivity::class.java)
                .setAction("${context.packageName}.widget.$route")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(RadarManager.EXTRA_OPEN, route)
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
