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
        versionCode = 31
        versionName = "0.1.30"
    }
    val releaseKeyFile = System.getenv("PENCILSDOWN_KEYSTORE")
    if (!releaseKeyFile.isNullOrBlank()) {
        signingConfigs.create("persistentRelease") {
            storeFile = file(releaseKeyFile)
            storeType = "PKCS12"
            storePassword = requireNotNull(System.getenv("PENCILSDOWN_STORE_PASSWORD"))
            keyAlias = requireNotNull(System.getenv("PENCILSDOWN_KEY_ALIAS"))
            keyPassword = requireNotNull(System.getenv("PENCILSDOWN_KEY_PASSWORD"))
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("persistentRelease")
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




