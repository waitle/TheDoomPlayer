package com.magicconch.survival.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 실제 지식베이스 문서로 AI 대화용 검색을 검증한다. */
class RetrievalTest {
    private val kb = KnowledgeBase.fromTexts(
        File("src/main/assets/kb").listFiles { f -> f.name.endsWith(".md") }!!.sortedBy { it.name }.map { it.readText() }
    )

    private fun ids(q: String) = kb.retrieve(q).map { it.chunk.article.id }

    @Test
    fun casualChatGetsNoGuide() {
        val casual = listOf(
            "안녕", "안녕하세요", "너 누구야?", "고마워", "오늘 기분 어때?", "심심해", "뭘 도와줄 수 있어?",
            "1 더하기 1은?", "파이썬이 뭐야", "핵심만 말해줘", "돈벌이 어떻게 해?", "그게 왜 그런 거야?",
            "더 자세히 설명해줘", "이불에 커피 쏟았어", "잠시 자세히 봐줘", "피곤하니까 나중에 할게",
            "다음에 보자", "왜 이렇게 심심해", "커피 많이 마셨어",
        )
        val leaked = casual.associateWith { ids(it) }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap<String, List<String>>(), leaked)
    }

    private fun chatIds(q: String) = ChatRetriever(kb).retrieve(q, Triage.detect(q)).map { it.chunk.article.id }

    /** 칩은 언어와 상관없이 한국어 검색어로 문서를 찾는다. 검색어가 원문과 어긋나거나 문서가 바뀌면 여기서 드러난다. */
    @Test
    fun quickAsksReachTheirArticle() {
        val expected = listOf("lost-hiker", "bleeding", "water-purify", "hypothermia", "snakebite", "fire", "disaster-earthquake", "signals")
        assertEquals(expected, QuickAsks.all.map { chatIds(it.searchKey).first() })
        val source = File("src/main/res/values-ko/strings_chat.xml").readText()
        val labels = Regex("name=\"ch_quick_\\d+\">([^<]+)<").findAll(source).map { it.groupValues[1] }.toList()
        assertEquals(labels, QuickAsks.all.map { it.searchKey })
        assertEquals("bleeding", Triage.detect(QuickAsks.all[1].searchKey, "fr")?.articleId)
    }

    @Test
    fun feelingsAndEverydayTalkGetNoGuide() {
        val talk = listOf(
            "오늘 너무 힘들어", "요즘 너무 외로워", "우울해", "불안해요", "무서워요", "잠이 안 와", "밤마다 잠을 못 자겠어",
            "친구랑 싸웠어", "기분이 안 좋아", "오늘 뭐 먹지", "저녁 뭐 먹을까", "머리가 복잡해", "이야기 좀 하자",
            "위로해줘", "죽고 싶어", "다 포기하고 싶어", "마음이 답답해", "눈물이 나", "혼자라서 무서워", "산에서 혼자라 너무 무서워",
        )
        assertEquals(emptyMap<String, List<String>>(), talk.associateWith { chatIds(it) }.filterValues { it.isNotEmpty() })
    }

    /** 감정이 섞여 있어도 위험한 상황이나 몸 상태는 근거를 잃으면 안 된다. */
    @Test
    fun feelingsDoNotHideDanger() {
        val expected = mapOf(
            "길을 잃어서 무서워요" to "lost-hiker",
            "추워서 너무 힘들어" to "hypothermia",
            "가슴이 답답하고 불안해요" to "stroke-heart",
            "뱀에 물렸는데 너무 무서워요" to "snakebite",
            "구조가 언제 올지 몰라서 불안해" to "contact-119",
            "무서워요 피가 안 멈춰요" to "bleeding",
            "환자가 불안해하고 식은땀을 흘려요" to "shock",
            "곰이 무서워요" to "animal-bite",
        )
        listOf("숨쉬기 힘들어요", "아이가 숨쉬기 힘들어해요", "어지럽고 기분이 이상해요").forEach { assertTrue(it, chatIds(it).isNotEmpty()) }
        expected.forEach { (q, id) -> assertTrue("$q -> ${chatIds(q)}", id in chatIds(q)) }
    }

    @Test
    fun feelingMidEmergencyKeepsTopic() {
        val r = ChatRetriever(kb)
        r.retrieve("뱀에 물렸어요", null)
        assertTrue(r.retrieve("너무 무서워요", null).isEmpty())
        assertEquals("snakebite", r.retrieve("그럼 어떻게 해?", null).first().chunk.article.id)
    }

    /** 응급·생존 질문은 어미, 조사, 띄어쓰기가 달라도 제 문서를 찾아야 한다. */
    @Test
    fun survivalQuestionsFindTheirGuide() {
        val expected = mapOf(
            "길을 잃었어요" to "lost-hiker",
            "출혈이 멈추지 않아요" to "bleeding",
            "물을 어떻게 정수하죠?" to "water-purify",
            "저체온증 증상과 대처" to "hypothermia",
            "뱀에 물렸어요" to "snakebite",
            "불을 피우는 방법" to "fire",
            "지진이 났어요" to "disaster-earthquake",
            "구조 신호 보내는 법" to "signals",
            "고산병 증상" to "altitude",
            "진드기에 물렸어" to "tick",
            "낙뢰 칠 때 어떻게 해" to "lightning",
            "심폐소생술 하는 법" to "cpr",
            "cpr 순서" to "cpr",
            "광견병 걱정돼" to "animal-bite",
            "매듭 묶는 법" to "knots",
            "등산 준비물 뭐 챙겨" to "hiking-10",
            "화상 입었어요" to "burns",
            "핵폭탄 터지면 어떻게 해" to "disaster-civil",
            // 어미가 붙은 응급 표현
            "심장마비 같아요" to "cpr",
            "저혈당 같아요" to "hypoglycemia",
            "쇼크 온 것 같아요" to "shock",
            "경련을 해요" to "seizure",
            "아이가 경련을 해요" to "seizure",
            "집에 불이 났어요" to "disaster-fire",
            "산에 불이 났어요" to "disaster-fire",
            "가슴이 너무 아파요" to "stroke-heart",
            "가슴이 답답하고 아파요" to "stroke-heart",
            "머리를 부딪혔어요" to "head-spine",
            "손을 데었어요" to "burns",
            "끓는 물에 데었어요" to "burns",
            "아기가 나올 것 같아요" to "childbirth",
            "팔이 부러진 것 같아요" to "fracture",
            "다리가 부러진 듯" to "fracture",
            "개한테 물렸어요" to "animal-bite",
            "원전 사고 났어요" to "disaster-civil",
            // 출혈
            "피를 많이 흘렸어요" to "bleeding",
            "피를 많이 흘려요" to "bleeding",
            "피도 많이 나요" to "bleeding",
            "피를 멈추지 못하겠어요" to "bleeding",
            "팔에서피가많이나요" to "bleeding",
            // 구조 요청
            "제발 도와주세요" to "contact-119",
            "누가 좀 도와주세요" to "contact-119",
            "살려!!" to "contact-119",
            "제발 살려" to "contact-119",
            "도와주세요 다쳤어요" to "contact-119",
            // 골절, 저체온, 물, 벌, 핵, 길
            "뼈가 보여요" to "fracture",
            "뼈가 튀어나왔어요" to "fracture",
            "뼈에 금 갔어요" to "fracture",
            "춥고 떨려요" to "hypothermia",
            "너무 춥고 덜덜 떨려요" to "hypothermia",
            "물도 없어요" to "water-sources",
            "물을 구해야 해요" to "water-sources",
            "물은 없어요" to "water-sources",
            "먹을물이 없어요" to "water-sources",
            "벌에쏘여서 아파요" to "bee-sting",
            "손을불에 데었어요" to "burns",
            "핵이 터졌어요" to "disaster-civil",
            "산에서 어디로 가는지 모르겠어요" to "lost-hiker",
            "어디지 여기" to "lost-hiker",
            // 2차 리뷰에서 나온 표현
            "피가 너무 많이 나요" to "bleeding",
            "피가 철철 나요" to "bleeding",
            "피가 멈추질 않아요" to "bleeding",
            "손에서 피나요" to "bleeding",
            "피범벅이에요" to "bleeding",
            "손가락이 잘렸어요" to "bleeding",
            "발목을 접질렸어요" to "fracture",
            "양수가 터졌어요" to "childbirth",
            "농약을 마셨어요" to "poison",
            "정신을 잃었어요" to "cpr",
            // 3차 리뷰에서 나온 표현
            "손 피나요" to "bleeding",
            "애가 피나요" to "bleeding",
            "다쳐서 피나요" to "bleeding",
            "넘어졌는데 피나요" to "bleeding",
            "넘어져서 피났어요" to "bleeding",
            "다리 피나요" to "bleeding",
            "머리 피나요" to "bleeding",
            "무릎 피났어요" to "bleeding",
            "피 토했어요" to "bleeding",
            "피를 토해요" to "bleeding",
            "피 줄줄 나요" to "bleeding",
            "피 엄청 많이 나요" to "bleeding",
            "맥박이 없어요" to "cpr",
            "여기가 어딘지 모르겠어요" to "lost-hiker",
            // 4차 리뷰에서 나온 표현
            "피 나면 어떻게 해?" to "bleeding",
            "꽃에 찔려서 피나요" to "bleeding",
            "피가 언제 멈춰요" to "bleeding",
            "다쳤는데 피는 언제 멈춰요" to "bleeding",
            // 5차 리뷰에서 나온 표현
            "피가 났어요" to "bleeding",
            "피가 좀 났어요" to "bleeding",
            "손에서 피가 났어요" to "bleeding",
            "손에 피가 났어요" to "bleeding",
            "피가 난다" to "bleeding",
            "피 난다" to "bleeding",
            "피 나" to "bleeding",
            "피 나네" to "bleeding",
            "피나" to "bleeding",
            "피 좀 나요" to "bleeding",
            "피 나와요" to "bleeding",
            "피를너무많이흘렸어요" to "bleeding",
            "독 먹었어요" to "poison",
            "도와주실래요" to "contact-119",
            "저 좀 도와주실 수 있나요" to "contact-119",
            "도와달라고 해야 해요" to "contact-119",
            "손이 떨려요" to "hypothermia",
            // 6차 리뷰에서 나온 표현
            "바다에 빠졌어요" to "drowning",
            "강에 빠졌어요" to "drowning",
            "한쪽 얼굴이 처졌어요" to "stroke-heart",
            "건물이 무너졌어요" to "disaster-earthquake",
            "피가 분수처럼 나와요" to "bleeding",
            "피 분수처럼 나와요" to "bleeding",
            "물이 차올라요" to "disaster-flood",
            "물에 사람이 빠졌어요" to "drowning",
            "물에 아이가 빠졌어요" to "drowning",
            "바다에 친구가 빠졌어요" to "drowning",
            "강에 아이가 빠졌어요" to "drowning",
            "호수에 아이가 빠졌어요" to "drowning",
            "한강에 사람이 빠졌어요" to "drowning",
            "사람이 바다에 빠졌어요" to "drowning",
        )
        val missed = expected.filter { (q, id) -> id !in ids(q) }.mapValues { (q, id) -> "$id, 실제: ${ids(q)}" }
        assertEquals(emptyMap<String, String>(), missed)
    }

    /** 불이 난 사람에게 불 피우는 법을 주면 안 된다. */
    @Test
    fun realFireNeverGetsFireStartingGuide() {
        val wrong = listOf(
            "불이 났어요", "집에 불이 났어요", "집에 불 났어요", "부엌에 불 났어요", "불이 번져요",
            "불이 크게 번지고 있어요", "불이 안 꺼져요", "불을 못 끄겠어요", "불났어요",
            "불이 꺼지지 않아요", "불이 너무 커요", "불이 안 잡혀요", "가스레인지에 불이 올라왔어요",
            "집이 불타요", "집이 불타고 있어요", "방이 불타고 있어", "불바다예요", "콘센트에서 불꽃이 튀어요",
            "기름불 어떻게 꺼", "옷에 불 붙었어요", "불이 옮겨 붙었어요", "불이 옮겨붙었어요", "집에 불이 나면 어떻게 해야 돼?",
            "불이 나면 어떻게 해?", "불 나면 어떻게 해?", "불나면 어떻게 해?", "머리카락에 불 붙었어요", "불 꺼지지 않아요",
        ).associateWith { ids(it) }.filterValues { "fire" in it || "disaster-fire" !in it }
        assertEquals(emptyMap<String, List<String>>(), wrong)
    }

    @Test
    fun wordsContainingFireAreNotARealFire() {
        listOf("이불 냄새 났어", "불량 났어", "모닥불이 잘 붙었어", "불이 안 붙었어요").forEach {
            assertFalse(it, Synonyms.isRealFire(it))
        }
        assertTrue(turns("불을 피우는 방법", "그럼 불이 안 붙으면?")[1].contains("fire"))
        assertTrue(ids("불이 안 붙었어요").contains("fire"))
    }

    @Test
    fun casualBloomingAndCoffeeAreNotBleeding() {
        listOf("벚꽃 언제 피나요", "꽃이 피나요", "담배 피나요", "커피가 많이 남았어", "레시피가 많이 있어", "카피를 많이 했어").forEach {
            assertFalse(it, "bleeding" in ids(it))
            assertEquals(it, null, Triage.detect(it))
        }
    }

    @Test
    fun weakTailIsCutFromRealQuestions() {
        assertEquals(listOf("snakebite"), ids("뱀에 물렸어요").distinct())
    }

    @Test
    fun libraryKeepsBroadSearch() {
        assertTrue(kb.searchArticles("안").isNotEmpty())
    }

    @Test
    fun followUpDetection() {
        listOf("왜?", "왜 위험해?", "그럼 얼마나 기다려?", "더 자세히 설명해줘", "그게 뭐야", "얼마나 눌러야 해?").forEach { assertTrue(it, FollowUp.detect(it)) }
        listOf("안녕", "고마워", "파이썬이 뭐야", "그리고 고마워", "더 놀자", "다음에 보자").forEach { assertFalse(it, FollowUp.detect(it)) }
    }

    private fun turns(vararg questions: String): List<String> {
        val r = ChatRetriever(kb)
        return questions.map { q -> r.retrieve(q, Triage.detect(q)).map { it.chunk.article.id }.joinToString(",") }
    }

    @Test
    fun followUpStaysOnTopic() {
        assertTrue(turns("출혈이 멈추지 않아요", "그럼 몇 분 눌러야 돼?")[1].contains("bleeding"))
        assertFalse(turns("출혈이 멈추지 않아요", "얼마나 눌러야 해?")[1].contains("choking"))
        assertEquals("snakebite", turns("뱀에 물렸어요", "왜 위험해?")[1].split(",").distinct().single())
        assertTrue(turns("저체온증 증상과 대처", "그럼 술 마시면 안 돼?")[1].contains("hypothermia"))
        // 이어지는 질문이 연달아 와도 주제가 유지된다.
        assertTrue(turns("뱀에 물렸어요", "왜?", "더 자세히 설명해줘")[2].contains("snakebite"))
    }

    @Test
    fun followUpNamingANewTopicLeavesTheOldOne() {
        val expected = mapOf(
            "아이가 경련을 몇 번 했어요" to "seizure",
            "왜 가슴이 아프지?" to "stroke-heart",
            "그럼 심장마비는?" to "cpr",
            "그럼 감전되면 어떻게 해?" to "electric",
            "쇼크는 언제 와?" to "shock",
            "저혈당은 얼마나 위험해?" to "hypoglycemia",
        )
        val wrong = expected.mapValues { (q, _) -> turns("뱀에 물렸어요", q)[1] }
            .filter { (q, got) -> expected.getValue(q) !in got || "snakebite" in got }
        assertEquals(emptyMap<String, String>(), wrong)
        assertTrue(turns("출혈이 멈추지 않아요", "다음은 뭐 해?")[1].contains("bleeding"))
    }

    /** 흔한 명사가 들어 있어도 앞 주제를 묻는 말이면 그 문서의 금지 사항·절이 근거에 남아야 한다. */
    @Test
    fun followUpWithCommonNounKeepsTheTopic() {
        val cases = listOf(
            Triple("뱀에 물렸어요", "그럼 다리 묶어도 돼?", "snakebite"),
            Triple("뱀에 물렸어요", "그럼 얼음 대도 돼?", "snakebite"),
            Triple("뱀에 물렸어요", "왜 팔을 올리면 안 돼?", "snakebite"),
            Triple("뱀에 물렸어요", "그럼 물 마셔도 돼?", "snakebite"),
            Triple("뱀에 물렸어요", "그럼 약 먹어도 돼?", "snakebite"),
            Triple("뱀에 물렸어요", "그럼 뭘 먼저 해야 돼?", "snakebite"),
            Triple("뱀에 물렸어요", "왜 필요해?", "snakebite"),
            Triple("뱀에 물렸어요", "119 언제 불러?", "snakebite"),
            Triple("심폐소생술 하는 법", "그럼 아기는 어떻게 해?", "cpr"),
            Triple("심폐소생술 하는 법", "그럼 아기는 몇 번 눌러?", "cpr"),
            Triple("음식이 목에 걸렸어요", "그럼 아기는 어떻게 해?", "choking"),
            Triple("출혈이 멈추지 않아요", "팔 언제까지 올려?", "bleeding"),
            Triple("출혈이 멈추지 않아요", "다리 언제까지 올려?", "bleeding"),
            Triple("저체온증 증상과 대처", "그럼 옷 벗어야 돼?", "hypothermia"),
            Triple("저체온증 증상과 대처", "그럼 불 쬐어도 돼?", "hypothermia"),
            Triple("불을 피우는 방법", "불 언제 꺼?", "fire"),
            Triple("불을 피우는 방법", "비 오면 어떻게 해?", "fire"),
        )
        val wrong = cases.map { (first, second, id) -> second to Pair(id, turns(first, second)[1]) }
            .filter { (_, r) -> !r.second.startsWith(r.first) }
        assertEquals(emptyList<Pair<String, Pair<String, String>>>(), wrong)
    }

    /** "~면" 질문은 주제 문서에 없는 말이면 새 상황이다. 응급을 앞 주제에 묻거나 잡담에 앞 문서를 붙이면 안 된다. */
    @Test
    fun conditionalQuestionOutsideTheTopicLeavesIt() {
        val emergencies = listOf(
            Triple("뱀에 물렸어요", "의식을 잃으면 어떻게 해?", "cpr"),
            Triple("출혈이 멈추지 않아요", "쓰러지면 어떻게 해?", "cpr"),
            Triple("뱀에 물렸어요", "머리 다치면 어떻게 해?", "head-spine"),
            Triple("출혈이 멈추지 않아요", "개한테 물리면 어떻게 해?", "animal-bite"),
            Triple("뱀에 물렸어요", "곰 만나면 어떻게 해?", "animal-bite"),
            Triple("뱀에 물렸어요", "팔이 부러지면 어떻게 해?", "fracture"),
            Triple("뱀에 물렸어요", "토하면 어떻게 해?", "poison"),
            Triple("심폐소생술 하는 법", "쇼크면 어떻게 해?", "shock"),
            Triple("길을 잃었어요", "물 떨어지면 어떻게 해?", "water-sources"),
            Triple("불을 피우는 방법", "옷에 불 붙으면 어떻게 해?", "disaster-fire"),
            Triple("뱀에 물렸어요", "불이 나면 어떻게 해?", "disaster-fire"),
            Triple("화상 입었어요", "피 나면 어떻게 해?", "bleeding"),
            Triple("지진이 났어요", "피 나면?", "bleeding"),
        )
        val missed = emergencies.map { (a, q, id) -> q to Pair(id, turns(a, q)[1]) }.filter { (_, r) -> r.first !in r.second }
        assertEquals(emptyList<Pair<String, Pair<String, String>>>(), missed)

        val chat = listOf(
            "뱀에 물렸어요" to "돈 없으면 어떻게 해?", "뱀에 물렸어요" to "심심하면?",
            "출혈이 멈추지 않아요" to "시험 망치면 어떻게 해?", "출혈이 멈추지 않아요" to "파이썬 배우면?",
            "저체온증 증상과 대처" to "회사 그만두면 어떻게 해?",
        )
        val stuck = chat.map { (a, q) -> q to turns(a, q)[1] }.filter { (_, got) ->
            listOf("snakebite", "bleeding", "hypothermia").any { it in got }
        }
        assertEquals(emptyList<Pair<String, String>>(), stuck)
        assertTrue(turns("뱀에 물렸어요", "그럼 붕대 감아도 돼?")[1].startsWith("snakebite"))
    }

    /** "그럼"이 붙어도 조건문은 주제 안의 이야기일 때만 앞 주제를 잇는다. */
    @Test
    fun anaphoricConditionalsStillCheckTheTopic() {
        val left = listOf(
            Triple("뱀에 물렸어요", "그럼 머리 부딪히면?", "head-spine"),
            Triple("뱀에 물렸어요", "머리를 부딪혔는데 얼마나 쉬어야 해?", "head-spine"),
            Triple("뱀에 물렸어요", "왜 머리가 아파?", "head-spine"),
            Triple("뱀에 물렸어요", "그럼 곰 만나면 어떻게 해?", "animal-bite"),
            Triple("뱀에 물렸어요", "그럼 벌 쏘이면?", "bee-sting"),
        ).map { (a, q, id) -> q to Pair(id, turns(a, q)[1]) }.filter { (_, r) -> r.first !in r.second }
        assertEquals(emptyList<Pair<String, Pair<String, String>>>(), left)

        val kept = listOf(
            Triple("불을 피우는 방법", "그럼 불이 안 붙으면?", "fire"),
            Triple("뱀에 물렸어요", "그럼 움직이면?", "snakebite"),
            Triple("뱀에 물렸어요", "그러면?", "snakebite"),
            Triple("심폐소생술 하는 법", "그럼 아기면?", "cpr"),
        ).map { (a, q, id) -> q to Pair(id, turns(a, q)[1]) }.filter { (_, r) -> !r.second.startsWith(r.first) }
        assertEquals(emptyList<Pair<String, Pair<String, String>>>(), kept)
    }

    /** 응급 카드가 뜬 턴부터는 그 상황이 주제다. */
    @Test
    fun triageCardStartsANewTopic() {
        assertFalse(turns("뱀에 물렸어요", "그럼 절단되면?", "얼마나 눌러?")[2].contains("snakebite"))
        assertFalse(turns("저체온증 증상과 대처", "그럼 심정지면?", "몇 번 눌러?")[2].contains("hypothermia"))
    }

    /** 카드 다음 턴에도 카드 문서가 1순위이고, 큰 출혈 질문의 근거에서 직접 압박 절이 빠지지 않는다. */
    @Test
    fun followUpAfterCardKeepsTheCoreSection() {
        listOf("피가 많이 나요", "피가 안 멈춰요").forEach { first ->
            listOf("얼마나 눌러?", "몇 분 눌러?").forEach { next ->
                val r = ChatRetriever(kb)
                r.retrieve(first, Triage.detect(first))
                val hits = r.retrieve(next, Triage.detect(next))
                assertEquals("$first → $next", "bleeding", hits.first().chunk.article.id)
                assertTrue("$first → $next: ${hits.map { it.chunk.heading }}", hits.any { "직접 압박" in it.chunk.heading })
            }
        }
        assertTrue(turns("말이 어눌해요", "그럼 어떻게 해?")[1].startsWith("stroke-heart"))
        assertTrue(turns("숨을 안 쉬고 피가 나요", "얼마나 눌러?")[1].contains("bleeding"))
        assertTrue(turns("물에 빠졌는데 숨을 안 쉬어요", "왜?")[1].contains("drowning"))
    }

    @Test
    fun everydaySentencesDoNotRaiseDrowningOrStrokeCards() {
        listOf("특강에 빠졌어요", "보강에 빠졌어", "건강에 푹 빠졌어", "선물에 빠졌어", "한쪽 어깨가 처졌어요", "커튼 한쪽이 처졌어", "가방 한쪽 끈이 처져").forEach {
            assertEquals(it, null, Triage.detect(it))
        }
        assertEquals("drowning", Triage.detect("바다에 아이가 빠졌어요")?.articleId)
        listOf("강물에 빠졌어요", "바닷물에 빠졌어요").forEach {
            assertEquals(it, "drowning", Triage.detect(it)?.articleId)
            assertTrue(it, "drowning" in ids(it))
        }
        listOf("얼굴 한쪽이 처졌어요", "입이 한쪽으로 처졌어요").forEach {
            assertEquals(it, "stroke-heart", Triage.detect(it)?.articleId)
            assertTrue(it, "stroke-heart" in ids(it))
        }
        assertEquals("stroke-heart", Triage.detect("한쪽 얼굴이 처졌어요")?.articleId)
        assertEquals("stroke-heart", Triage.detect("한쪽 팔이 마비됐어요")?.articleId)
    }

    @Test
    fun blockedBleedingCardsSurviveMissingSpaces() {
        listOf("피가너무많이나요", "피를너무많이흘렸어요", "피가정말많이나요", "피가계속멈추지않아요").forEach {
            assertEquals(it, "bleeding", Triage.detect(it)?.articleId)
        }
        assertEquals(null, Triage.detect("피곤해서 많이 잤어"))
        assertFalse("bleeding" in ids("꽃이 피는 나무"))
        assertFalse("bleeding" in ids("피난 경로 알려줘"))
    }

    /** 이어지는 질문은 주제 문서 안에서 질문에 맞는 절을 앞에 둔다. 주제는 다음 턴에도 유지된다. */
    @Test
    fun followUpPicksTheMatchingSectionAndKeepsTopicForNextTurn() {
        val r = ChatRetriever(kb)
        r.retrieve("심폐소생술 하는 법", null)
        val infant = r.retrieve("그럼 아기는 어떻게 해?", null)
        assertTrue(infant.map { it.chunk.heading }.toString(), infant.any { "영아" in it.chunk.heading || "소아" in it.chunk.heading })
        assertEquals("cpr", r.retrieve("왜?", null).first().chunk.article.id)
    }

    @Test
    fun pinnedTriageLeavesRoomForASecondEmergency() {
        assertTrue(turns("숨을 안 쉬고 피가 나요")[0].contains("bleeding"))
        assertTrue(turns("물에 빠졌는데 숨을 안 쉬어요")[0].startsWith("cpr"))
        assertTrue(turns("물에 빠졌는데 숨을 안 쉬어요")[0].contains("drowning"))
    }

    @Test
    fun newEmergencyOverridesTopicAndChatClearsIt() {
        assertTrue(turns("뱀에 물렸어요", "그럼 피가 많이 나면?")[1].contains("bleeding"))
        assertEquals("", turns("뱀에 물렸어요", "안녕", "왜?")[2])
    }

    @Test
    fun triageArticleIsAlwaysInTheContext() {
        assertTrue(turns("친구가 물에 빠졌어")[0].startsWith("drowning"))
        assertTrue(turns("사람이 물에 빠졌어요")[0].startsWith("drowning"))
        assertTrue(turns("한쪽 팔이 마비됐어요")[0].startsWith("stroke-heart"))
    }

    @Test
    fun triageBleedingCard() {
        assertEquals(null, Triage.detect("피곤해서 많이 잤어"))
        assertEquals(null, Triage.detect("커피 많이 마셨어"))
        listOf("피가 멈추지 않아요", "피를 많이 흘렸어요", "피도 많이 나요", "피를 멈추지 못하겠어요", "팔에서피가많이나요").forEach {
            assertEquals(it, "bleeding", Triage.detect(it)?.articleId)
        }
    }
}
