plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

// Encrypted LAN Wi-Fi Sync between desktop and Android Valen: pairing, discovery, CRDT profile &
// listening merge, playlist reconciliation, and live remote playback control. Plain JVM module so
// both app-desktop and app-android consume the exact same protocol and merge logic.
dependencies {
    api(project(":core"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.zxing.core)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test { useJUnitPlatform() }
