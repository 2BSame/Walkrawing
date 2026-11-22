// 버전은 이 PC의 Gradle 캐시에 이미 있는 것(AGP 9.4.0, Gradle 9.6.0)에 맞췄다.
// AGP 9부터 Kotlin이 내장이라 kotlin-android 플러그인을 따로 넣지 않는다.
plugins {
    id("com.android.application") version "9.4.0" apply false
}
