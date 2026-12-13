plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
}

// Valen's version, read once for every module: the name, and the number Android and the updater
// compare. Keep in step with core's ValenVersion (core/src/commonMain/.../Updates.kt).
val valenVersion: String = (findProperty("valen.version") as String? ?: error("valen.version is not set")).trim()
val valenVersionParts = Regex("""^(\d{1,2})\.(\d{1,2})\.(\d{1,2})(?:-(alpha|beta|rc)(?:\.(\d{1,2})(?:\.(\d))?)?)?$""")
    .matchEntire(valenVersion)
    ?: error("valen.version '$valenVersion' is not MAJOR.MINOR.PATCH[-alpha|beta|rc[.N[.SUB]]]")
val (valenMajor, valenMinor, valenPatch, valenStage, valenN, valenSub) = valenVersionParts.destructured
require(valenMajor.toInt() <= 20) { "valen.version major must be <= 20 ($valenVersion)" }
val valenStageRank = if (valenStage.isEmpty()) {
    9999
} else {
    val base = when (valenStage) {
        "alpha" -> 1000
        "beta" -> 2000
        else -> 3000
    }
    base + (valenN.toIntOrNull() ?: 0) * 10 + (valenSub.toIntOrNull() ?: 0)
}
val valenVersionCode: Int =
    ((valenMajor.toInt() * 10_000 + valenMinor.toInt() * 100 + valenPatch.toInt()) * 10_000) + valenStageRank
// jpackage's version, four numbers: Windows' MSI removes the installed copy only when its own
// ProductVersion is newer, and three numbers leave every alpha at 1.0.0 (core's
// ValenVersion.installerVersion is the same rule).
val valenInstallerVersion = "$valenMajor.$valenMinor.$valenPatch.$valenStageRank"
extra["valenVersion"] = valenVersion
extra["valenVersionCode"] = valenVersionCode
extra["valenInstallerVersion"] = valenInstallerVersion

// `./gradlew -q printVersion` → "1.0.0-alpha.2 10000102", for the release workflow's manifest.
tasks.register("printVersion") {
    val line = "$valenVersion $valenVersionCode"
    doLast { println(line) }
}
