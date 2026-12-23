// Garmin Connect over plain HTTP (OkHttp): sign-in, sending workouts and reading runs.
// Plain JVM, so the sign-in flow can be tested without a device.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":domain"))
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coroutines.core)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockwebserver)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test { useJUnitPlatform() }
