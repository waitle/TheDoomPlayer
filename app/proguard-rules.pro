# LiteRT-LM 은 JNI 에서 리플렉션/네이티브 심볼로 클래스를 참조한다.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn javax.**
-dontwarn org.kxml2.**
# Bouncy Castle 은 경량 API 를 직접 호출한다. 쓰지 않는 JCA 프로바이더가 참조하는 클래스 경고만 끈다.
-dontwarn org.bouncycastle.**

# 자료 팩: zstd-jni 와 번들 SQLite 는 JNI 가 자바 클래스·메서드 이름으로 찾으므로 줄이거나 이름을 바꾸면 안 된다.
-keep class com.github.luben.zstd.** { *; }
-keep class androidx.sqlite.driver.bundled.** { *; }

# 게임 탐색 모듈(Rust)은 탐색을 멈출지 물을 때 이 메서드를 이름으로 찾는다.
-keep interface com.magicconch.survival.game.GameEngine$Stop { *; }
