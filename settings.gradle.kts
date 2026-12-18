pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroup("cz.adaptech.tesseract4android") } }
    }
}
rootProject.name = "MagicConch"
include(":app", ":kb-core", ":packtool", ":agent-core", ":brouter")
// PC 실험실(시나리오·측정)은 비공개다. 공개 저장소에는 폴더가 없다.
if (file("llmlab").isDirectory) include(":llmlab")
