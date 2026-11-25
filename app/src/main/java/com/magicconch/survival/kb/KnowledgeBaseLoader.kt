package com.magicconch.survival.kb

import android.content.Context

/** assets/kb 의 md 파일로 내장 지식베이스를 만든다. 검색 로직은 :kb-core 에 있고 여기는 안드로이드 자산 읽기만 맡는다. */
fun KnowledgeBase.Companion.load(context: Context): KnowledgeBase {
    val files = context.assets.list("kb")?.filter { it.endsWith(".md") }?.sorted().orEmpty()
    return fromTexts(files.map { f ->
        context.assets.open("kb/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }
    })
}
