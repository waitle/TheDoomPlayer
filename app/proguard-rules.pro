# LiteRT-LM 은 JNI 에서 리플렉션/네이티브 심볼로 클래스를 참조한다.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class org.mapsforge.** { *; }
-dontwarn org.mapsforge.**
-dontwarn javax.**
-dontwarn org.kxml2.**
