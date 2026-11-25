package com.magicconch.survival.satellite

/**
 * 상대 기기 시계가 내 시계보다 얼마나 앞서는지(상대 − 나, ms)를 추정한다.
 *
 * 메시지 하나마다 표본 = 보낸 시각(상대 시계) − 받은 시각(내 시계) = 시계 차이 − 전달 지연. 지연은 0 이상이라
 * 최근 표본 가운데 가장 큰 값이 실제 차이에 가장 가깝다. 늦게 전달되거나 다시 틀어진 옛 메시지는 표본을 작게 만들 뿐이라
 * 추정을 끌어올리지 못한다. 상대가 시계를 고쳐 맞춘 경우를 따라가도록 [WINDOW_MS] 안의 표본만 쓴다.
 *
 * 내 시계가 바뀌면(네트워크·GPS로 맞춤, 재부팅) 그 전 표본은 다른 잣대로 잰 것이다. 표본마다 [base](벽시계 − 부팅 뒤 흐른 시간,
 * 즉 부팅 시각)를 함께 적어 두고, 지금과 [BASE_TOLERANCE_MS] 넘게 다르면 버린다. 이것이 없으면 내 시계가 앞으로 뛴 뒤
 * 30분 동안 모든 명령이 낡아 보여 버려진다.
 */
object ClockSkew {
    const val WINDOW_MS = 30 * 60_000L
    const val KEEP = 24
    const val BASE_TOLERANCE_MS = 5_000L

    /** 추정을 믿기 위한 최소 표본 수. 표본이 하나뿐이면 그 메시지 자신이 '방금 보낸 것'으로 보이기 때문이다. */
    const val MIN_SAMPLES = 3

    data class Sample(val receivedAt: Long, val skew: Long, val base: Long)

    /** 지금 내 시계의 잣대. 벽시계를 바꾸거나 재부팅하면 달라진다. */
    fun base(): Long = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()

    fun sameBase(s: Sample, base: Long): Boolean = kotlin.math.abs(s.base - base) <= BASE_TOLERANCE_MS

    fun add(samples: List<Sample>, receivedAt: Long, sentAt: Long, base: Long): List<Sample> =
        (samples.filter { receivedAt - it.receivedAt in 0..WINDOW_MS && sameBase(it, base) } + Sample(receivedAt, sentAt - receivedAt, base)).takeLast(KEEP)

    /** 상대 − 나. 표본이 모자라면 null. [samples] 는 이미 지금 잣대([sameBase])로 거른 것이어야 한다. */
    fun offset(samples: List<Sample>, now: Long): Long? {
        val recent = samples.filter { now - it.receivedAt in 0..WINDOW_MS }
        return if (recent.size < MIN_SAMPLES) null else recent.maxOf { it.skew }
    }

    /** 상대 시계로 찍힌 [sentAt] 이 내 시계로 얼마나 지났는지. 추정이 없으면 null. */
    fun age(samples: List<Sample>, now: Long, sentAt: Long): Long? = offset(samples, now)?.let { now + it - sentAt }

    fun encode(samples: List<Sample>): String = samples.joinToString(";") { "${it.receivedAt},${it.skew},${it.base}" }

    fun decode(text: String?): List<Sample> = text.orEmpty().split(';').mapNotNull { part ->
        val f = part.split(',').takeIf { it.size == 3 }?.map { it.toLongOrNull() ?: return@mapNotNull null } ?: return@mapNotNull null
        Sample(f[0], f[1], f[2])
    }
}
