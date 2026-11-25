package com.magicconch.survival.tools

/** 도구 탭의 버튼 순서 계산. 저장된 경로와 지금 쓸 수 있는 경로가 달라도 항목을 잃지 않는다. */
object ToolMenu {
    /** 저장 순서를 따르되, 없어진 도구는 빼고 새로 생긴 도구는 기본 순서대로 뒤에 붙인다. */
    fun ordered(saved: List<String>, available: List<String>): List<String> {
        val kept = saved.distinct().filter { it in available }
        return kept + available.filter { it !in kept }
    }

    /** 홈 화면에 전용 버튼(메신저는 메시 상태 칸)이 이미 있어 빠른 도구에 또 올리지 않는 도구. */
    val onHomeAlready = setOf("tool/sos", "tool/beacon", "tool/mesh", "tool/diary")

    /** 홈의 빠른 도구. 사용자가 정한 순서의 앞쪽을 쓰고, 숨긴 도구와 홈에 이미 있는 도구는 뺀다. */
    fun forHome(ordered: List<String>, hidden: Set<String>, count: Int = 4): List<String> =
        ordered.filter { it !in hidden && it !in onHomeAlready }.take(count)

    /** [route]를 [delta]칸 옮긴다. 범위를 벗어나면 그대로 둔다. */
    fun move(order: List<String>, route: String, delta: Int): List<String> {
        val from = order.indexOf(route)
        val to = from + delta
        if (from < 0 || to !in order.indices) return order
        return order.toMutableList().apply { add(to, removeAt(from)) }
    }

    /**
     * 종류(그룹) 순서대로 묶은 도구 순서. 종류 안에서는 [order] 의 순서를 따른다.
     * 도구 탭이 종류별로 묶여 보이므로 설정의 순서와 홈 빠른 도구도 이 순서를 쓴다.
     */
    fun <G> grouped(order: List<String>, groups: List<G>, groupOf: (String) -> G): List<String> =
        groups.flatMap { g -> order.filter { groupOf(it) == g } } + order.filter { groupOf(it) !in groups }

    /** 같은 종류 안에서만 [route] 를 [delta] 칸 옮긴다. 종류 밖으로는 넘어가지 않는다. */
    fun <G> moveInGroup(order: List<String>, route: String, delta: Int, groupOf: (String) -> G): List<String> {
        val from = order.indexOf(route)
        val to = from + delta
        if (from < 0 || to !in order.indices || groupOf(order[to]) != groupOf(route)) return order
        return order.toMutableList().apply { add(to, removeAt(from)) }
    }

    const val MAX_SLOTS = 8

    /** 홈 빠른 도구 한 줄에 둘 칸 수. 화면 폭(dp)을 글자 배율로 나눈 만큼 들어가는 만큼만, 줄마다 2~4칸(두 줄이라 전체 4~8칸). */
    fun slotsPerRow(widthDp: Int, fontScale: Float): Int =
        ((widthDp / fontScale.coerceAtLeast(1f) - 28f) / 84f).toInt().coerceIn(2, 4)

    /**
     * 홈 빠른 도구 [count]칸에 들어갈 도구. 사용자가 칸마다 고른 도구([custom], 빈 문자열은 안 고름)를 먼저 두고,
     * 비는 칸은 설정 순서의 기본 도구로 채운다. 이미 고른 도구는 기본으로 또 넣지 않는다.
     */
    fun homeSlots(ordered: List<String>, hidden: Set<String>, custom: List<String>, available: Set<String>, count: Int): List<String> {
        val chosen = (0 until count).map { i -> custom.getOrNull(i)?.takeIf { it in available } }
        val pool = forHome(ordered, hidden, maxOf(MAX_SLOTS, count)).filter { it !in chosen }.iterator()
        return chosen.mapNotNull { it ?: if (pool.hasNext()) pool.next() else null }
    }

    /** [slot] 칸에 [route] 를 고른 목록. 빈 문자열이면 그 칸을 기본으로 되돌린다. */
    fun withSlot(custom: List<String>, slot: Int, route: String): List<String> =
        (0 until MAX_SLOTS).map { i -> if (i == slot) route else custom.getOrNull(i).orEmpty() }
}
