import java.util.Properties

plugins {
    id("com.android.application")
}

// 고정 서명 키 설정(아래 android.signingConfigs). 파일이 없으면 비어 있다
val keyProps = Properties().apply {
    rootProject.file("keystore/keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.walkrawing.recorder"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.walkrawing.recorder"
        minSdk = 26          // Android 8.0. 포그라운드 서비스·java.time을 그대로 쓸 수 있는 최소 버전
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // 폰에서 소리 내기(2-5): FluidSynth 안드로이드 빌드가 arm64만 쓰도록(받은 .so는 tools/fetch_native.py)
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }   // libfluidsynth·liboboe가 libc++_shared를 씀
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    // 표지 편집기(../../cover_studio)를 앱에 넣는다: 화면 코드만 복사(예시 이미지·옛 편집기 제외), 앱은 오프라인으로 연다
    // AGP 9는 srcDir에 Provider를 넣으면 거부한다 → 폴더(File)로 넘긴다. 복사는 아래 copyCoverStudio(preBuild 전)가 한다
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/coverAssets").get().asFile)

    // 사운드폰트(SF3)·예시 기록(zip)은 압축하지 않고 넣는다: 이미 압축된 파일이라 줄지 않고, 압축하면 assets.openFd로 열 수 없다
    androidResources { noCompress += listOf("sf3", "zip", "ogg") }

    // 단위 테스트 메모리를 폰 수준으로 묶는다(largeHeap 보통 512MB): 곡 마무리(MixSmokeTest)가 이 안에서 돌아야 한다
    testOptions { unitTests.all { it.maxHeapSize = "384m" } }

    buildFeatures {
        buildConfig = true   // Metadata.csv에 앱 버전을 남긴다
    }

    // 고정 서명 키(2026-11-25): 어느 PC에서 빌드해도 같은 키로 서명해야 폰의 앱 위에 덮어서 업데이트된다(걸음 기록·앨범 유지).
    // 키는 ../keystore/(git 제외). 없으면 그 PC의 기본 디버그 키를 쓴다 → 폰의 앱과 키가 다르면 설치가 거부된다.
    val fixedKey = if (keyProps.isEmpty) null else signingConfigs.create("walkrawing") {
        storeFile = rootProject.file("keystore/" + keyProps.getProperty("storeFile"))
        storePassword = keyProps.getProperty("storePassword")
        keyAlias = keyProps.getProperty("keyAlias")
        keyPassword = keyProps.getProperty("keyPassword")
    }

    buildTypes {
        debug {
            if (fixedKey != null) signingConfig = fixedKey
        }
        release {
            isMinifyEnabled = false
            if (fixedKey != null) signingConfig = fixedKey
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.9.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    // Walkrawing 화면(app 패키지): PC 서버와 통신·파일 받기를 뒤에서 돌린다
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
    // 작곡 엔진(engine 패키지) 테스트: 파이썬 결과(test/resources/golden/*.json)와 비교. 안드로이드의 org.json은 JVM 테스트에서 비어 있다
    testImplementation("org.json:json:20240303")
}

val copyCoverStudio by tasks.registering(Copy::class) {
    from(rootProject.layout.projectDirectory.dir("../cover_studio")) {
        include("index.html", "css/**", "js/**")
    }
    into(layout.buildDirectory.dir("generated/coverAssets/cover_studio"))
}
// 앱에 든 기본 데이터(2026-12-06 사용자 지시): 사용자가 준 걸음 기록 일부 + 미리 만든 하루 노래·3D 영상(기록 내보내기와 같은 zip).
// GPS가 있어 저장소에는 없다(walk_recorder_java/starter/, git 제외). 없으면 기본 데이터 없이 빌드된다. 앱은 Starter.kt가 처음 열 때 한 번 가져온다
val copyStarter by tasks.registering(Copy::class) {
    from(rootProject.layout.projectDirectory.dir("starter")) { include("walkrawing_starter.zip") }
    into(layout.buildDirectory.dir("generated/coverAssets/starter"))
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(copyCoverStudio, copyStarter) }
