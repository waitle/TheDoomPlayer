plugins {
    alias(libs.plugins.kotlin.jvm)
}

// 안드로이드에 기대지 않는 순수 Kotlin 모듈. 앱과 PC 용 packtool 이 같은 토크나이저·BM25·팩 포맷을 쓴다.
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
    // 테스트 출력(한글 질의·실패 메시지)이 콘솔 인코딩에 깨지지 않게 한다.
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

dependencies {
    // SQLiteConnection 인터페이스만 쓴다. 드라이버(번들 SQLite)는 앱·packtool 이 각자 넣는다.
    api(libs.androidx.sqlite)
    // 앱은 AAR, packtool 은 JAR 로 같은 클래스를 넣으므로 여기서는 컴파일에만 쓴다.
    compileOnly(libs.zstd.jni)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.sqlite.bundled)
    testImplementation(libs.zstd.jni)
}
