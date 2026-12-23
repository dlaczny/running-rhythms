plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.dlaczny.runningrhythms"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.dlaczny.runningrhythms"
        minSdk = 26
        targetSdk = 37
        versionCode = 26
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Release signing comes from environment variables (set from GitHub Secrets in CI).
    // Without them the release build is unsigned and CI publishes the debug APK instead.
    val releaseKeystore = System.getenv("RR_KEYSTORE_FILE")
    if (releaseKeystore != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseKeystore)
            storePassword = System.getenv("RR_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RR_KEY_ALIAS")
            keyPassword = System.getenv("RR_KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    buildFeatures { compose = true }
    // Lists the languages of res/values-* (plus English, the default) so per-app language works on Android 13+.
    androidResources { generateLocaleConfig = true }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(project(":garmin"))
    implementation(project(":host"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.serialization.json)
    implementation(libs.glance.appwidget)
    implementation(libs.work.runtime)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.junit4)
}
