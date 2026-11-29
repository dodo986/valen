plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(project(":core"))
    // The desktop implements the sink's transport (a process stopped where it is); this is the
    // same contract `host:android` implements with ExoPlayer.
    api(project(":libs:audio"))
    api(project(":libs:web"))
    api(project(":libs:spotify"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.dbus.core)
    implementation(libs.dbus.unix)
    // Windows only in practice: a job object so the browser dies with Valen, process
    // suspend/resume for the ffplay sink, and DPAPI for a browser's cookie store. The jar is
    // inert on Linux (its native stubs are only loaded when a class is first used).
    implementation(libs.jna)
    implementation(libs.jna.platform)
    // A browser's cookie store is SQLite, and a Windows machine has neither `sqlite3` nor
    // `python3`: this is the reader of last resort (and the only one that needs no outside tool).
    implementation(libs.sqlite)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test { useJUnitPlatform() }
