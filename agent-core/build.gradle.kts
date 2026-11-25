plugins {
    alias(libs.plugins.kotlin.jvm)
}

// 안드로이드에 기대지 않는 순수 Kotlin 모듈. 앱과 PC 실험실(:llmlab)이 같은 프롬프트·상황판·도구·대화 흐름을 쓴다.
// 그래서 PC 에서 모델과 대화하며 고친 프롬프트가 그대로 기기에서 돈다.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// AI 판단·응답 규칙: 비공개(src/private) 또는 공개 기본 구현(src/open). 루트 build.gradle.kts 가 고른다.
val aiVariant = rootProject.extra["aiVariant"] as String
kotlin.sourceSets.named("main") { kotlin.srcDir("src/$aiVariant/kotlin") }
if (aiVariant == "private") kotlin.sourceSets.named("test") { kotlin.srcDir("src/privateTest/kotlin") }

tasks.withType<Test> {
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

dependencies {
    api(project(":kb-core"))
    testImplementation(libs.junit)
}
