plugins {
    id("com.android.application") version "9.2.1"

    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
}

android {
    namespace = "com.pencilsdown.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.pencilsdown.app"
        minSdk = 23
        targetSdk = 36
        versionCode = 15
        versionName = "0.1.14"
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

dependencies {
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}




