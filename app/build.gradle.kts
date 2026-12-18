import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val releaseVersion = Properties().apply {
    load(providers.fileContents(rootProject.layout.projectDirectory.file("scripts/release-version.properties")).asText.get().reader())
}
val androidNdkVersion = "29.0.14206865"

android {
    namespace = "com.magicconch.survival"
    compileSdk = 37
    // Snapdragon 가속 백엔드와 같은 NDK로 빌드한다. r29는 16KB 페이지 정렬을 기본으로 사용한다.
    ndkVersion = androidNdkVersion

    defaultConfig {
        // Play 에 올라가는 패키지 이름. 코드 패키지(namespace)와 따로 간다. 바꾸면 res/xml/shortcuts.xml 의 targetPackage 도 같이 바꾼다.
        applicationId = "cc.notepads.magicconch"
        minSdk = 29
        targetSdk = 36
        versionCode = providers.gradleProperty("magicConchVersionCode").orNull?.toInt()
            ?: releaseVersion.getProperty("versionCode").toInt()
        versionName = providers.gradleProperty("magicConchVersionName").orNull
            ?: releaseVersion.getProperty("versionName")
        // 온디바이스 LLM(LiteRT-LM)·지도(MapLibre) 는 arm64 기기가 대상. 에뮬레이터용 x86_64 도 유지.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        // llama.cpp(GGUF) 백엔드. 소스는 llama-jni/ 에 있고 llama.cpp 는 고정한 태그를 받아 온다.
        externalNativeBuild {
            cmake {
                // 라이브러리 여러 개가 예외와 STL 객체를 주고받으므로 C++ 런타임을 하나로 나눠 쓴다.
                // targets 로 거르지 않는다. CPU 변형(libggml-cpu-*.so)은 링크가 아니라 실행 중에 올리는 것이라, 거르면 APK 에서 빠진다.
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../llama-jni/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Play 업로드 키. 키와 비밀번호는 저장소 밖에 두고, 경로만 -PkeystoreProps 나 ~/.gradle/gradle.properties 의 keystoreProps 로 알려 준다.
    // 없으면 릴리스도 디버그 키로 서명된다(개인 설치용). Play 에는 올릴 수 없다. release.sh 는 이 설정과 상관없이 서명을 비운다.
    val keystoreProps = providers.gradleProperty("keystoreProps").orNull?.let(::file)?.takeIf { it.isFile }
    if (keystoreProps != null) {
        val p = Properties().apply { keystoreProps.inputStream().use(::load) }
        signingConfigs.create("upload") {
            storeFile = file(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }

    // AI 판단 규칙의 세부 동작을 확인하는 테스트는 비공개 소스와 함께 src/privateTest 에 둔다.
    if (rootProject.extra["aiVariant"] == "private") sourceSets.getByName("test").kotlin.directories.add("src/privateTest/java")

    packaging {
        jniLibs {
            useLegacyPackaging = true // 네이티브 라이브러리를 압축 해제해 LiteRT 와 llama.cpp(CPU 변형 고르기)가 직접 로드
            // Hexagon DSP 에서 도는 라이브러리다. 안드로이드용 strip 이 건드리면 DSP 가 올리지 못한다.
            keepDebugSymbols += "**/libggml-htp-*.so"
        }
        resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }
    androidResources { noCompress += listOf("md", "gzip", "pbf") } // gzip: 이미 압축된 약 팩. 다시 압축하지 않고 길이를 바로 읽는다
}

dependencies {
    implementation(project(":kb-core"))
    implementation(project(":agent-core"))
    // 오프라인 길찾기 엔진(BRouter, MIT)
    implementation(project(":brouter"))
    // 자료 팩 읽기: 플랫폼 SQLite 대신 번들 SQLite(FTS5 포함, PC 빌드와 같은 버전)와 zstd 를 쓴다.
    implementation(libs.androidx.sqlite.bundled)
    implementation("com.github.luben:zstd-jni:${libs.versions.zstd.get()}@aar")

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.heifwriter)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.litertlm)
    implementation(libs.onnxruntime.android)
    implementation(libs.maplibre)
    implementation(libs.play.services.nearby)
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.zxing.core)
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation(libs.androidx.core.uwb)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}

// ---- 게임 탐색 모듈(Rust, game-engine/) ----
// 체스·장기·오목 컴퓨터의 탐색. cargo 로 ABI 마다 빌드해 APK 에 넣고, 단위 테스트가 쓸 PC 용도 하나 만든다.
// 필요한 것: rustup 과 `rustup target add aarch64-linux-android x86_64-linux-android`.
val gameEngineDir = rootProject.file("game-engine")
val gameEngineLibs = layout.buildDirectory.dir("gameEngineLibs")
val gameEngineAndroidTarget = gameEngineDir.resolve("target/android-$androidNdkVersion")
val gameEngineAbis = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android")
val hostOs = System.getProperty("os.name").lowercase()
val ndkHostTag = if ("windows" in hostOs) "windows-x86_64" else if ("mac" in hostOs) "darwin-x86_64" else "linux-x86_64"

fun Exec.gameEngineSources() {
    workingDir = gameEngineDir
    inputs.dir(gameEngineDir.resolve("src"))
    inputs.files(gameEngineDir.resolve("Cargo.toml"), gameEngineDir.resolve("Cargo.lock"), gameEngineDir.resolve(".cargo/config.toml"))
}

val cargoGameEngine = gameEngineAbis.map { (abi, triple) ->
    tasks.register<Exec>("cargoGameEngine_$abi") {
        gameEngineSources()
        outputs.file(gameEngineAndroidTarget.resolve("$triple/release/libconchgame.so"))
        commandLine("cargo", "build", "--release", "--target", triple, "--target-dir", gameEngineAndroidTarget.absolutePath)
        val ndk = androidComponents.sdkComponents.ndkDirectory
        doFirst {
            val clang = ndk.get().asFile.resolve("toolchains/llvm/prebuilt/$ndkHostTag/bin/clang" + if ("windows" in hostOs) ".exe" else "")
            environment("CARGO_TARGET_${triple.uppercase().replace('-', '_')}_LINKER", clang.absolutePath)
        }
    }
}

val syncGameEngineLibs = tasks.register<Sync>("syncGameEngineLibs") {
    dependsOn(cargoGameEngine)
    gameEngineAbis.forEach { (abi, triple) ->
        from(gameEngineAndroidTarget.resolve("$triple/release/libconchgame.so")) { into(abi) }
    }
    into(gameEngineLibs)
}

android.sourceSets.getByName("main").jniLibs.directories.add(gameEngineLibs.get().asFile.absolutePath)
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(syncGameEngineLibs)
}

// llama.cpp 의 가속 백엔드(Hexagon NPU, Adreno GPU)는 Gradle 이 만들지 않는다. `bash llama-jni/build-accel.sh`(Docker)가 만들어 jniLibs 에 넣는다.
// 빠진 채로 빌드해도 앱은 돌지만 조용히 CPU 로만 돈다. 디버그 빌드는 알리기만 하고, 릴리스 빌드는 -PcpuOnly 를 주지 않으면 멈춘다.
// 검사는 따로 둔 태스크가 한다. 라이브러리를 합치는 태스크에 넣으면 그 태스크가 캐시에서 나오거나 최신이라 건너뛸 때 검사도 건너뛴다.
val accelLibDir = file("src/main/jniLibs/arm64-v8a")
val cpuOnlyAllowed = providers.gradleProperty("cpuOnly").isPresent
fun registerAccelCheck(release: Boolean) = tasks.register("checkLlamaAccelLibs" + if (release) "Release" else "Debug") {
    val dir = accelLibDir
    val allowed = cpuOnlyAllowed
    outputs.upToDateWhen { false }
    doLast {
        val present = dir.list()?.toSet() ?: emptySet()
        val missing = listOf("libmagicaccel-hexagon.so", "libmagicaccel-opencl.so").filterNot { it in present } +
            // Hexagon 백엔드는 NPU 세대별 라이브러리(libggml-htp-v*.so)가 같이 있어야 돈다.
            if (present.none { it.startsWith("libggml-htp-v") }) listOf("libggml-htp-v*.so") else emptyList()
        if (missing.isNotEmpty()) {
            val message = "llama.cpp accelerator libraries are missing (${missing.joinToString()}): this build runs the models on the CPU only. " +
                "Run `bash llama-jni/build-accel.sh` (needs Docker) to build them" + if (release) ", or pass -PcpuOnly to ship a CPU-only release." else "."
            if (release && !allowed) throw GradleException(message)
            logger.warn("WARNING: $message")
        }
    }
}
val accelCheckDebug = registerAccelCheck(release = false)
val accelCheckRelease = registerAccelCheck(release = true)
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(if (name.contains("Release")) accelCheckRelease else accelCheckDebug)
}

val gameEngineHostLib = gameEngineDir.resolve(
    "target/release/" + if ("windows" in hostOs) "conchgame.dll" else if ("mac" in hostOs) "libconchgame.dylib" else "libconchgame.so",
)
val cargoGameEngineHost = tasks.register<Exec>("cargoGameEngineHost") {
    gameEngineSources()
    outputs.file(gameEngineHostLib)
    commandLine("cargo", "build", "--release")
}
tasks.withType<Test>().configureEach {
    dependsOn(cargoGameEngineHost)
    systemProperty("conch.game.lib", gameEngineHostLib.absolutePath)
}
