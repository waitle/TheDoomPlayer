package com.magicconch.survival.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs

/**
 * 홈 화면에 놓는 위젯. [key] 는 설정에 저장하는 이름이라 바꾸지 않는다.
 * 폭·높이는 칸 수다. 폭의 상한은 그 기기의 칸 수([HomeLayout.columnsFor])라 따로 두지 않는다.
 * [defaultW] 가 0 이면 한 줄을 가득 채운다.
 */
enum class HomeWidget(
    val key: String,
    @StringRes val title: Int,
    @StringRes val desc: Int,
    val minW: Int,
    val minH: Int,
    val maxH: Int,
    val defaultW: Int,
    val defaultH: Int,
) {
    CONTROL("control", R.string.hg_w_control, R.string.hg_w_control_desc, 2, 1, 2, 0, 1),
    DISASTER("disaster", R.string.hg_w_disaster, R.string.hg_w_disaster_desc, 2, 1, 1, 0, 1),
    QUICK_TOOLS("quick_tools", R.string.hg_w_quick, R.string.hg_w_quick_desc, 1, 1, 4, 0, 2),
    DIARY("diary", R.string.hg_w_diary, R.string.hg_w_diary_desc, 2, 1, 1, 0, 1),
    AI("ai", R.string.hg_w_ai, R.string.hg_w_ai_desc, 2, 1, 1, 0, 1),
    BAROMETER("barometer", R.string.hg_w_baro, R.string.hg_w_baro_desc, 2, 1, 3, 0, 2),
    MINIMAP("minimap", R.string.hg_w_minimap, R.string.hg_w_minimap_desc, 2, 2, 6, 0, 3),
    SUPPLIES("supplies", R.string.hg_w_supplies, R.string.hg_w_supplies_desc, 2, 1, 2, 0, 1),
    TIMER("timer", R.string.hg_w_timer, R.string.hg_w_timer_desc, 2, 1, 3, 0, 1),
    MESSENGER("messenger", R.string.hg_w_messenger, R.string.hg_w_messenger_desc, 2, 1, 4, 0, 2),
    ACTIVE("active", R.string.hg_w_active, R.string.hg_w_active_desc, 2, 1, 3, 0, 1),
    SITUATIONS("situations", R.string.hg_w_situations, R.string.hg_w_situations_desc, 2, 2, 3, 0, 2),
    LOCATION("location", R.string.hg_w_location, R.string.hg_w_location_desc, 2, 1, 2, 0, 1),
    SUN("sun", R.string.hg_w_sun, R.string.hg_w_sun_desc, 2, 1, 1, 2, 1),
    WALKIE("walkie", R.string.hg_w_walkie, R.string.hg_w_walkie_desc, 2, 2, 4, 0, 2);

    companion object {
        fun of(key: String): HomeWidget? = entries.firstOrNull { it.key == key }
    }
}

/** 홈에 놓인 위젯 하나와 그 크기(칸). */
data class WidgetSlot(val widget: HomeWidget, val w: Int, val h: Int)

/** 칸 위에 자리를 잡은 위젯. [x], [y] 는 왼쪽 위 칸. */
data class PlacedWidget(val slot: WidgetSlot, val x: Int, val y: Int) {
    val right: Int get() = x + slot.w
    val bottom: Int get() = y + slot.h
    fun contains(cx: Int, cy: Int): Boolean = cx in x until right && cy in y until bottom
}

/**
 * 홈 위젯 배치의 계산. 화면과 떨어진 순수 함수라 단위 시험으로 확인한다.
 * 위젯의 자리는 순서로 정한다. 앞에서부터 들어갈 수 있는 가장 위·왼쪽 칸에 채워 넣으므로(빈칸 메우기)
 * 칸 수가 다른 기기나 회전한 화면에서도 겹치거나 화면 밖으로 나가지 않는다. 옮기기는 순서를 바꾸는 일이다.
 */
object HomeLayout {
    const val MIN_COLUMNS = 4
    const val MAX_COLUMNS = 8
    /** 한 칸의 최소 폭(dp, 글자 배율 1 기준). 이보다 좁아지면 칸 수를 줄인다. */
    const val CELL_MIN_DP = 84f
    /** 한 줄의 높이(dp, 글자 배율 1 기준). 상태 칸·스위치 한 줄·입력 칸이 꼭 들어가는 높이다. */
    const val ROW_DP = 68f
    const val GAP_DP = 8f

    /** 기본 홈. 지금까지의 홈 화면과 같은 차례(제어 대시보드 → 재난 스위치 → 빠른 도구 → 일지 → AI)다. */
    val DEFAULT_ORDER = listOf(HomeWidget.CONTROL, HomeWidget.DISASTER, HomeWidget.QUICK_TOOLS, HomeWidget.DIARY, HomeWidget.AI)

    /**
     * 기기에 맞춘 칸 수. 폭([widthDp])을 한 칸 최소 폭으로 나누고, 반 폭 위젯이 딱 맞게 짝수로 내린다.
     * 글자를 키우면 칸도 넓어져 칸 수가 줄어든다.
     */
    fun columnsFor(widthDp: Int, fontScale: Float): Int {
        val cell = CELL_MIN_DP * fontScale.coerceIn(1f, 1.5f)
        val raw = (widthDp / cell).toInt()
        return (raw / 2 * 2).coerceIn(MIN_COLUMNS, MAX_COLUMNS)
    }

    /** 한 줄 높이(dp). 큰 글자에서도 내용이 잘리지 않게 글자 배율을 따라 늘린다. */
    fun rowHeightDp(fontScale: Float): Float = ROW_DP * fontScale.coerceIn(1f, 1.4f)

    /** 태블릿 홈을 두 단으로 나눠 채울 만큼 칸이 많은지. 칸이 이보다 적으면 휴대폰처럼 한 줄을 가득 채운다. */
    const val WIDE_SPLIT_COLUMNS = 8

    /**
     * 위젯의 처음 크기. 태블릿([wide])에서 칸이 넉넉하면 한 줄을 다 쓰는 위젯도 반 폭으로 놓아 두 단으로 나란히 선다.
     */
    fun defaultSize(w: HomeWidget, cols: Int, wide: Boolean = false): WidgetSlot {
        val full = if (wide && cols >= WIDE_SPLIT_COLUMNS) cols / 2 else cols
        return clamp(WidgetSlot(w, if (w.defaultW <= 0) full else w.defaultW, w.defaultH), cols)
    }

    fun defaults(cols: Int): List<WidgetSlot> = DEFAULT_ORDER.map { defaultSize(it, cols) }

    /**
     * 태블릿 기본 홈. 휴대폰 홈의 위젯에 작은 지도·상황 버튼·메신저·무전을 더한다.
     * 칸이 넉넉하면 왼쪽 단(제어·재난·빠른 도구·상황·무전)과 오른쪽 단(지도·메신저·일지·AI)으로 나뉘도록 차례와 높이를 맞췄다.
     */
    fun wideDefaults(cols: Int): List<WidgetSlot> {
        if (cols < WIDE_SPLIT_COLUMNS) return (DEFAULT_ORDER + WIDE_EXTRA).map { defaultSize(it, cols) }
        val half = cols / 2
        return listOf(
            WidgetSlot(HomeWidget.CONTROL, half, 1),
            WidgetSlot(HomeWidget.MINIMAP, half, 4),
            WidgetSlot(HomeWidget.DISASTER, half, 1),
            WidgetSlot(HomeWidget.QUICK_TOOLS, half, 2),
            WidgetSlot(HomeWidget.SITUATIONS, half, 2),
            WidgetSlot(HomeWidget.MESSENGER, half, 3),
            WidgetSlot(HomeWidget.WALKIE, half, 3),
            WidgetSlot(HomeWidget.DIARY, half, 1),
            WidgetSlot(HomeWidget.AI, half, 1),
        ).map { clamp(it, cols) }
    }

    private val WIDE_EXTRA = listOf(HomeWidget.MINIMAP, HomeWidget.SITUATIONS, HomeWidget.MESSENGER, HomeWidget.WALKIE)

    /** 위젯이 허용하는 크기 안으로, 폭은 칸 수 안으로 맞춘다. */
    fun clamp(s: WidgetSlot, cols: Int): WidgetSlot {
        val minW = s.widget.minW.coerceAtMost(cols)
        return s.copy(w = s.w.coerceIn(minW, cols), h = s.h.coerceIn(s.widget.minH, s.widget.maxH))
    }

    /** 같은 위젯이 두 번 들어 있으면 앞의 것만 남기고, 크기를 맞춘다. */
    fun normalize(slots: List<WidgetSlot>, cols: Int): List<WidgetSlot> =
        slots.distinctBy { it.widget }.map { clamp(it, cols) }

    /** 앞에서부터 차례로 들어갈 수 있는 가장 위·왼쪽 칸에 둔다. */
    fun place(slots: List<WidgetSlot>, cols: Int): List<PlacedWidget> {
        val taken = ArrayList<BooleanArray>()
        fun free(x: Int, y: Int, w: Int, h: Int): Boolean {
            for (yy in y until y + h) {
                val row = taken.getOrNull(yy) ?: continue
                for (xx in x until x + w) if (row[xx]) return false
            }
            return true
        }
        fun mark(x: Int, y: Int, w: Int, h: Int) {
            while (taken.size < y + h) taken.add(BooleanArray(cols))
            for (yy in y until y + h) for (xx in x until x + w) taken[yy][xx] = true
        }
        return normalize(slots, cols).map { s ->
            var y = 0
            var spot: Pair<Int, Int>? = null
            while (spot == null) {
                for (x in 0..cols - s.w) if (free(x, y, s.w, s.h)) { spot = x to y; break }
                y++
            }
            mark(spot.first, spot.second, s.w, s.h)
            PlacedWidget(s, spot.first, spot.second)
        }
    }

    /** 배치 전체가 차지하는 줄 수. */
    fun rows(placed: List<PlacedWidget>): Int = placed.maxOfOrNull { it.bottom } ?: 0

    /**
     * 칸 ([cx], [cy]) 에 내려놓았을 때 들어갈 순서. 그 칸을 차지한 위젯의 자리로, 빈칸이면 그 칸 뒤에 오는 첫 위젯의 자리로,
     * 그런 위젯도 없으면 맨 끝으로 간다.
     */
    fun indexAt(placed: List<PlacedWidget>, cx: Int, cy: Int): Int {
        placed.indexOfFirst { it.contains(cx, cy) }.takeIf { it >= 0 }?.let { return it }
        val after = placed.indexOfFirst { it.y > cy || (it.y == cy && it.x > cx) }
        return if (after >= 0) after else placed.size
    }

    fun move(slots: List<WidgetSlot>, from: Int, to: Int): List<WidgetSlot> {
        if (from !in slots.indices) return slots
        val list = slots.toMutableList()
        val item = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), item)
        return list
    }

    fun resize(slots: List<WidgetSlot>, widget: HomeWidget, w: Int, h: Int, cols: Int): List<WidgetSlot> =
        slots.map { if (it.widget == widget) clamp(it.copy(w = w, h = h), cols) else it }

    fun remove(slots: List<WidgetSlot>, widget: HomeWidget): List<WidgetSlot> = slots.filterNot { it.widget == widget }

    fun add(slots: List<WidgetSlot>, widget: HomeWidget, cols: Int, wide: Boolean = false): List<WidgetSlot> =
        if (slots.any { it.widget == widget }) slots else slots + defaultSize(widget, cols, wide)

    /** "control:4x1;disaster:4x1" 꼴. */
    fun encode(slots: List<WidgetSlot>): String = slots.joinToString(";") { "${it.widget.key}:${it.w}x${it.h}" }

    /** [encode] 의 반대. 모르는 위젯·깨진 칸은 건너뛴다. 저장된 것이 없으면 null. */
    fun decode(text: String?, cols: Int): List<WidgetSlot>? {
        if (text == null) return null
        if (text.isBlank()) return emptyList()
        return normalize(
            text.split(';').mapNotNull { part ->
                val (k, size) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
                val w = HomeWidget.of(k) ?: return@mapNotNull null
                val (sw, sh) = size.split('x').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
                WidgetSlot(w, sw, sh)
            },
            cols,
        )
    }
}

/**
 * 칸 수마다 따로 저장한 홈 배치. 휴대폰과 펼친 폴더블처럼 칸 수가 다르면 각자 고친 배치를 쓴다.
 * 태블릿 홈([wide])은 화면 전체가 한 격자라 칸 수가 같은 휴대폰(가로로 눕힌 휴대폰)과도 따로 저장한다.
 * 화면이 저장된 값을 바로 다시 그리도록 고친 배치는 상태로도 들고 있는다.
 */
object HomeLayouts {
    private val cache = mutableStateMapOf<String, List<WidgetSlot>>()

    private fun key(cols: Int, wide: Boolean) = if (wide) "home_layout_wide_$cols" else "home_layout_$cols"

    private fun defaults(cols: Int, wide: Boolean) = if (wide) HomeLayout.wideDefaults(cols) else HomeLayout.defaults(cols)

    fun get(prefs: Prefs, cols: Int, wide: Boolean): List<WidgetSlot> {
        val k = key(cols, wide)
        return cache[k] ?: HomeLayout.decode(prefs.getString(k), cols) ?: defaults(cols, wide)
    }

    fun set(prefs: Prefs, cols: Int, wide: Boolean, slots: List<WidgetSlot>) {
        val k = key(cols, wide)
        val n = HomeLayout.normalize(slots, cols)
        cache[k] = n
        prefs.putString(k, HomeLayout.encode(n))
    }

    fun reset(prefs: Prefs, cols: Int, wide: Boolean) {
        val k = key(cols, wide)
        prefs.remove(k)
        cache[k] = defaults(cols, wide)
    }
}

/** 홈 화면 편집 상태. 설정의 홈 구성에서 "홈에서 편집"을 누르면 켜고 홈으로 데려간다. */
object HomeEdit {
    var editing by mutableStateOf(false)

    /** 화면 이동을 맡은 쪽이 홈으로 옮기고 끈다. */
    var homeRequested by mutableStateOf(false)

    fun openOnHome() {
        editing = true
        homeRequested = true
    }
}

/**
 * 홈에서 지운(밀어 치운) 비콘 SOS 와 비상채널 경고. 같은 신호는 다시 띄우지 않고, 새 신호가 오면 다시 띄운다.
 * 앱을 다시 켜면 비워져, 아직 남아 있는 신호를 한 번 더 보여 준다.
 */
object HomeDismissals {
    private val dismissed = mutableStateMapOf<String, Boolean>()

    fun isDismissed(key: String): Boolean = dismissed[key] == true

    fun dismiss(key: String) { dismissed[key] = true }

    /** 비콘 SOS 경고의 열쇠. 같은 비콘들이 보이는 동안은 같은 열쇠다. */
    fun beaconKey(ids: Collection<String>): String = "beacon:" + ids.sorted().joinToString(",")

    /** 비상채널 경고의 열쇠. 새 메시지가 오면 바뀐다. */
    fun sosKey(roomId: String, lastAt: Long): String = "sos:$roomId:$lastAt"
}
