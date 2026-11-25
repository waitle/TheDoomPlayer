package com.magicconch.survival.walkie

/** 사용자가 저장해 둔 채널 코드 목록. 코드는 한 줄이므로 줄바꿈으로 이어 저장한다. */
object WalkieChannels {
    const val MAX_CODE = 40
    private val PUBLIC = listOf("1", "2", "3", "4", "5")
    /** 처음 보여 줄 채널. 누르기 쉬운 화면을 위해 셋만 둔다. */
    private val DEFAULTS = PUBLIC.take(3)

    /** 저장한 적이 없으면(null) 기본 채널로 시작한다. 빈 문자열은 사용자가 전부 지운 상태다. 예전 기본 목록(1~5)을 그대로 둔 사람도 새 기본 목록을 본다. */
    fun decode(saved: String?): List<String> {
        val codes = saved?.split('\n')?.filter { it.isNotBlank() } ?: return DEFAULTS
        return if (codes == PUBLIC) DEFAULTS else codes
    }

    fun encode(codes: List<String>): String = codes.joinToString("\n")

    fun clean(code: String): String = code.replace('\n', ' ').replace('\r', ' ').trim().take(MAX_CODE)

    fun same(a: String, b: String): Boolean = WalkieChannel.normalize(a) == WalkieChannel.normalize(b)

    /** 대소문자만 다른 코드는 같은 채널이므로 다시 넣지 않는다. */
    fun add(codes: List<String>, code: String): List<String> {
        val c = clean(code)
        return if (c.isEmpty() || codes.any { same(it, c) }) codes else codes + c
    }

    fun remove(codes: List<String>, code: String): List<String> = codes.filterNot { same(it, code) }

    fun isPublic(code: String): Boolean = code.trim() in PUBLIC
}
