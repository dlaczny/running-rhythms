plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}

// OneDrive locks files in build/ while syncing, which breaks Gradle's clean-up of test results.
// When the checkout lives in OneDrive, keep build output in the local app data folder instead.
if (rootDir.absolutePath.contains("OneDrive")) {
    val local = System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir")
    allprojects {
        layout.buildDirectory.set(file("$local/running-rhythms-build/${project.path.removePrefix(":").ifEmpty { "root" }}"))
    }
}
