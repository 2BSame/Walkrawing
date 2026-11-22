plugins {
    id("com.android.application")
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
    }

    buildFeatures {
        buildConfig = true   // Metadata.csv에 앱 버전을 남긴다
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    testImplementation("junit:junit:4.13.2")
}
