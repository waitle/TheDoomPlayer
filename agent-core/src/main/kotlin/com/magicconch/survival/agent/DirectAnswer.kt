package com.magicconch.survival.agent

import java.math.BigDecimal

/** 사용자의 이전 발언만 시간순으로 받는다. 대화 중에 계산한 양은 재고에 저장하지 않는다. */
object DirectAnswer {
    data class Result(val text: String, val fromInventory: Boolean)
    private val spaces = Regex("\\s+")
    private fun clean(text: String) = text.replace(spaces, "").trimEnd('?', '？', '.', '!').removeSuffix("요")
    private val battery = Regex("(?:지금|현재)?(?:내)?(?:휴대폰|폰|기기)?배터리(?:가|는)?(?:잔량)?(?:몇(?:퍼센트|프로|퍼|%)|얼마나|얼마)(?:야|지|예|인가|남았어|남았지|남았나)?")
    private val stock = Regex(
        "(?:지금|현재)?(.+?)(?:이|가|은|는|도|으로|로)?(" +
            "(?:몇(?:개|병|봉지|팩|캔)|얼마나|얼마)남(?:아|았지|았어|았나|았니|았을까)|" +
            "(?:남은)?(?:개수|수량|재고)(?:만|알려줘|보여줘)?|" +
            "몇개등록(?:돼|되어)있(?:어|지|나)|(?:등록해둔(?:거|것))?(?:이름|목록)(?:(?:이랑|과|및)(?:개수|수량))?(?:알려줘|보여줘))",
    )
    private val countRequest = Regex("^몇(개|병|봉지|팩|캔)")
    private fun decimal(amount: Double) = BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString()

    private fun SupplyItem.count(): Double? = when (unit) {
        "개", "병", "봉지", "봉", "캔", "팩" -> qty
        else -> packs
    }?.takeIf { it.isFinite() && it >= 0 }

    private val numbers = listOf("한", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉", "열")
    private val number = "(?:${numbers.joinToString("|")}|[1-9][0-9]{0,3})"
    private fun value(text: String) = text.toIntOrNull() ?: (numbers.indexOf(text) + 1)
    private val share = Regex("($number)명(?:이|이서)?(?:똑같이|균등하게)?나누면(?:한명당|각자|인당)몇개(?:야|지|씩|씩이야)?")
    private val use = Regex("(?:내가)?(?:방금)?(하나|둘|${number}개)(?:를|을)?먹었어[.,]?(?:이제)?몇개남(?:았어|았지|아)")
    private val correction = Regex("(?:정정할게|아니|다시보니)?[.,]?($number)개(?:가아니라|말고)($number)개를?(?:먹은거야|먹었어)[.,]?(?:이제)?몇개남(?:았어|았지|아)")
    private fun used(match: MatchResult): Int = when (val count = match.groupValues[1]) {
        "하나" -> 1
        "둘" -> 2
        else -> value(count.removeSuffix("개"))
    }

    fun answer(question: String, snapshot: AppSnapshot, said: List<String>): String? =
        resolve(question, snapshot, said)?.text

    fun resolve(question: String, snapshot: AppSnapshot, said: List<String>): Result? {
        if (question.length > 160) return null
        val q = clean(question)
        if (battery.matches(q)) {
            return snapshot.batteryPercent?.takeIf { it in 0..100 }?.let { Result("배터리 $it%입니다.", false) }
        }
        if (!use.matches(q) && !correction.matches(q)) stock.matchEntire(q)?.let { match ->
            val items = lookup(match, snapshot)
            val (subject, request) = match.destructured
            val requestedUnit = countRequest.find(request)?.groupValues?.get(1)
            val quantity = requestedUnit != null && !subject.endsWith("먹었어")
            if (items.isEmpty() && quantity && subject.length in 2..30 && subject.all { it.isLetterOrDigit() } &&
                snapshot.supplies.none { subject in clean(it.name) }
            ) return Result("등록된 ${subject} 항목이 없습니다.", true)
            if (items.isEmpty()) return@let
            if (items.any { !it.qty.isFinite() || it.qty < 0 }) return null
            if (requestedUnit != null && items.any { it.count() == null }) return null
            return Result(items.joinToString(", ", "등록 재고 기준으로 ", "입니다.") {
                val total = decimal(it.qty) + it.unit
                val packs = it.packs
                val quantityText = if (requestedUnit != null && packs != null) {
                    "${it.name} ${decimal(packs)}$requestedUnit (총 $total)"
                } else "${it.name} $total"
                val days = SupplyBatch.total(listOf(SupplyBatch(it.days, it.daysToExpiry))).days?.takeIf { d -> d > 0 }
                val expiry = it.daysToExpiry
                when {
                    expiry != null && expiry < 0 -> "$quantityText (기한 경과)"
                    days == null -> quantityText
                    else -> {
                        val rounded = BigDecimal.valueOf(days).setScale(1, java.math.RoundingMode.DOWN).stripTrailingZeros()
                        if (rounded.signum() == 0) "$quantityText (0.1일분 미만)"
                        else "$quantityText (약 ${rounded.toPlainString()}일분)"
                    }
                }
            }, true)
        }

        val split = share.matchEntire(q)
        val consumed = use.matchEntire(q)
        val revised = correction.matchEntire(q)
        if (split == null && consumed == null && revised == null) return null

        // 가정으로 나눈 양은 차감하지 않는다. 여러 번 차감하거나 화제가 바뀐 대화는 추측하지 않는다.
        var index = said.lastIndex
        fun previous() = said.getOrNull(index--)?.let(::clean)
        if (revised != null) {
            val prior = use.matchEntire(previous() ?: return null) ?: return null
            if (used(prior) != value(revised.groupValues[1])) return null
        }
        var origin = previous() ?: return null
        if (share.matches(origin)) origin = previous() ?: return null
        val match = stock.matchEntire(origin) ?: return null
        val item = lookup(match, snapshot).singleOrNull() ?: return null
        val count = item.count() ?: return null
        if (item.category != SupplyCategory.FOOD || count % 1.0 != 0.0 || count > Int.MAX_VALUE ||
            (item.daysToExpiry ?: 0) < 0) return null
        val qty = count.toInt()
        if (split != null) {
            val people = value(split.groupValues[1])
            if (people < 2 || qty % people != 0) return null
            return Result("${item.name} 기준으로 한 명당 ${qty / people}개씩입니다.", true)
        }
        val amount = if (revised != null) value(revised.groupValues[2]) else used(consumed ?: return null)
        if (amount > qty) return null
        return Result("말씀하신 소비량을 빼면 ${item.name} ${qty - amount}개가 남습니다.", true)
    }

    private fun lookup(match: MatchResult, snapshot: AppSnapshot): List<SupplyItem> {
        val subject = match.groupValues[1]
        val category = if (subject == "물") SupplyCategory.WATER else subject
        val exact = snapshot.supplies.filter { clean(it.name) == subject || clean(it.category) == category }
        if (exact.isNotEmpty()) return exact
        return snapshot.supplies.filter { item ->
            item.baseName?.let { clean(it).equals(subject, ignoreCase = true) } == true
        }
    }
}
