plugins {
    `java-library`
}

// BRouter v1.7.10 (MIT, https://github.com/abrensch/brouter) 의 길찾기 엔진.
// util·codec·expressions·mapaccess·core 다섯 모듈의 소스를 고치지 않고 한 모듈로 묶었다(LICENSE 참고).
// 앱 쪽 연결은 btools/router/RouteHints.java 하나뿐이다.
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:-options")
}
