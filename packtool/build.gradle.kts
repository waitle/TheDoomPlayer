plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

// PC 에서 자료 팩(.kbpack)을 만들고 점검하는 명령줄 도구. 앱과 같은 :kb-core 코드로 자르고 색인한다.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

application {
    mainClass.set("com.magicconch.packtool.MainKt")
    applicationName = "packtool"
    applicationDefaultJvmArgs = listOf("-Xmx2g", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

tasks.named<JavaExec>("run") {
    // `gradlew :packtool:run --args="..."` 에서 상대 경로가 저장소 루트 기준이 되게 한다.
    workingDir = rootProject.projectDir
}

dependencies {
    implementation(project(":kb-core"))
    // 앱과 같은 번들 SQLite(FTS5 포함)와 zstd. 같은 라이브러리로 만들어야 기기에서 그대로 읽힌다.
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.zstd.jni)
    implementation(libs.json)
    // PDF·HTML 입력. 팩을 만드는 PC 쪽에서만 쓰고 앱에는 들어가지 않는다.
    implementation(libs.pdfbox)
    implementation(libs.jsoup)

    testImplementation(libs.junit)
}

tasks.withType<Test> {
    // 테스트 출력(한글 질의·실패 메시지)이 콘솔 인코딩에 깨지지 않게 한다.
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}
