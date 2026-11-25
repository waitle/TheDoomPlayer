plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
}

// AI 판단 기준과 응답 규칙(프롬프트·상황판·응급 감지)은 비공개 소스 src/private 에 있다.
// 그 폴더가 없으면(공개 저장소) 같은 이름의 기본 구현 src/open 으로 빌드한다. 비공개 소스가 있어도 -Pai=open 으로 공개판을 빌드해 볼 수 있다.
extra["aiVariant"] =
    if (file("agent-core/src/private").isDirectory && providers.gradleProperty("ai").orNull != "open") "private" else "open"
