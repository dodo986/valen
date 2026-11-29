import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Properties
import javax.imageio.ImageIO

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { jvmToolchain(21) }

// Lyprio's address and signing key are the builder's own, never in the source: a Gradle property,
// the environment, or the git-ignored local.properties (the names Metrolist uses, which also carry
// into an Android build from the same file). Without them the desktop asks LRCLIB alone.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun lyprioSetting(name: String): String =
    (providers.gradleProperty(name).orNull ?: System.getenv(name) ?: localProperties.getProperty(name)).orEmpty().trim()
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val generateLyprioConfig = tasks.register("generateLyprioConfig") {
    val url = lyprioSetting("LYPRIO_BASE_URL")
    val key = lyprioSetting("LYPRIO_HMAC_KEY")
    inputs.property("url", url)
    inputs.property("key", key)
    val out = layout.buildDirectory.dir("generated/lyprio/kotlin")
    outputs.dir(out)
    doLast {
        val file = out.get().file("app/valen/desktop/LyprioBuild.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            /* SPDX-License-Identifier: GPL-3.0-only */
            package app.valen.desktop

            /** Lyprio's endpoint as this build was given it; both are empty when it was not (see Lyrics.kt). */
            internal object LyprioBuild {
                const val URL = ${quoted(url)}
                const val KEY = ${quoted(key)}
            }

            """.trimIndent(),
        )
    }
}

kotlin.sourceSets["main"].kotlin.srcDir(generateLyprioConfig)

// The version this build is, and where its updates come from (VALEN_UPDATE_REPO overrides the
// repository, for a fork's own releases).
val valenVersion = rootProject.extra["valenVersion"] as String
val valenVersionCode = rootProject.extra["valenVersionCode"] as Int
val valenInstallerVersion = rootProject.extra["valenInstallerVersion"] as String
val generateBuildInfo = tasks.register("generateBuildInfo") {
    val repo = lyprioSetting("VALEN_UPDATE_REPO").ifEmpty { "dodo986/valen" }
    inputs.property("version", valenVersion)
    inputs.property("code", valenVersionCode)
    inputs.property("repo", repo)
    val out = layout.buildDirectory.dir("generated/buildinfo/kotlin")
    outputs.dir(out)
    doLast {
        val file = out.get().file("app/valen/desktop/ValenBuild.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            /* SPDX-License-Identifier: GPL-3.0-only */
            package app.valen.desktop

            /** What this build is: its version, the number updates are compared by, where they come from. */
            internal object ValenBuild {
                const val VERSION = ${quoted(valenVersion)}
                const val CODE = $valenVersionCode
                const val UPDATE_REPO = ${quoted(repo)}
            }

            """.trimIndent(),
        )
    }
}
kotlin.sourceSets["main"].kotlin.srcDir(generateBuildInfo)

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(project(":providers:spotify"))
    implementation(project(":providers:native"))
    implementation(project(":providers:lyrics"))
    implementation(project(":libs:update"))
    implementation(project(":libs:audio"))
    implementation(project(":host:desktop"))
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.dbus.core)
    implementation(libs.dbus.unix)
    implementation(compose.desktop.currentOs)
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test { useJUnitPlatform() }

// ── Windows packaging ────────────────────────────────────────────────────────────────────────────
//
// The build host decides the package: a Linux host makes the .deb and the AppImage, a Windows host
// makes the installer `.exe` (jpackage's EXE type, which is a WiX-made bootstrapper around the MSI
// — only a Windows machine can build one).
val onWindowsHost: Boolean = org.gradle.internal.os.OperatingSystem.current().isWindows
val onLinuxHost: Boolean = org.gradle.internal.os.OperatingSystem.current().isLinux

/**
 * Windows wants an `.ico`, and the checkout has one PNG. The icon is a 256×256 PNG wrapped in an
 * ICO container, which Vista and later read directly (no bitmap mask, no palette).
 */
val windowsIcon = tasks.register("windowsIcon") {
    val source = project.file("src/main/resources/valen.png")
    val out = layout.buildDirectory.file("icons/valen.ico")
    inputs.file(source)
    outputs.file(out)
    doLast {
        val source2 = ImageIO.read(source) ?: error("valen.png is not a readable image")
        val edge = 256
        val scaled = BufferedImage(edge, edge, BufferedImage.TYPE_INT_ARGB)
        val painter = scaled.createGraphics()
        painter.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        painter.drawImage(source2, 0, 0, edge, edge, null)
        painter.dispose()
        val png = ByteArrayOutputStream()
        ImageIO.write(scaled, "png", png)
        val image = png.toByteArray()
        val file = out.get().asFile
        file.parentFile.mkdirs()
        file.outputStream().use { sink ->
            fun le16(value: Int) {
                sink.write(value and 0xFF)
                sink.write((value shr 8) and 0xFF)
            }
            fun le32(value: Int) {
                le16(value and 0xFFFF)
                le16((value ushr 16) and 0xFFFF)
            }
            le16(0); le16(1); le16(1) // reserved, type = icon, one image
            sink.write(0); sink.write(0) // width 0 means 256
            sink.write(0); sink.write(0) // height 0 means 256
            le16(1); le16(32) // colour planes (1), bits per pixel (32)
            le32(image.size); le32(22) // image bytes, then where they start
            sink.write(image)
        }
    }
}

/**
 * Chrome for Valen's own playback engine, staged where jpackage will pick it up as an application
 * resource (`<app>\app\resources\chrome\chrome.exe`). `scripts/windows-chrome.ps1` puts the runtime
 * in `.tools/chrome-win`; without it the package relies on the machine's Chrome or Edge, which
 * every Windows 10 and 11 machine has.
 */
val stageWindowsBrowser = tasks.register("stageWindowsBrowser") {
    val source = rootProject.layout.projectDirectory.dir(".tools/chrome-win")
    val destination = layout.buildDirectory.dir("appResources/windows/chrome")
    // Not `inputs.dir`: the folder is absent in a checkout that has no bundle, and Gradle refuses
    // a declared input that does not exist. Whether a bundle is there is the input.
    inputs.property("bundled", project.provider { File(source.asFile, "chrome.exe").isFile })
    outputs.dir(destination)
    doLast {
        val from = source.asFile
        val to = destination.get().asFile
        to.deleteRecursively()
        if (!File(from, "chrome.exe").isFile) {
            logger.lifecycle("stageWindowsBrowser: no bundle in .tools/chrome-win (scripts/windows-chrome.ps1 makes one); the package will use the machine's browser")
            return@doLast
        }
        from.copyRecursively(to, overwrite = true)
        writeNoShortcutPreferences(to)
        logger.lifecycle("stageWindowsBrowser: bundled ${File(to, "chrome.exe").length() / (1024 * 1024)} MB of Chrome")
    }
}

/**
 * FFmpeg for Valen's native playback, staged where jpackage picks it up as an application
 * resource (`<app>\app\resources\ffmpeg\ffplay.exe`). `scripts/windows-ffmpeg.ps1` puts a build
 * in `.tools/ffmpeg-win`; without it the package relies on the machine's own FFmpeg.
 */
val stageWindowsFfmpeg = tasks.register("stageWindowsFfmpeg") {
    val source = rootProject.layout.projectDirectory.dir(".tools/ffmpeg-win")
    val destination = layout.buildDirectory.dir("appResources/windows/ffmpeg")
    inputs.property("bundled", project.provider { File(source.asFile, "ffplay.exe").isFile })
    outputs.dir(destination)
    doLast {
        val from = source.asFile
        val to = destination.get().asFile
        to.deleteRecursively()
        if (!File(from, "ffplay.exe").isFile) {
            logger.lifecycle("stageWindowsFfmpeg: no bundle in .tools/ffmpeg-win (scripts/windows-ffmpeg.ps1 makes one); the package will use the machine's FFmpeg")
            return@doLast
        }
        from.copyRecursively(to, overwrite = true)
        logger.lifecycle("stageWindowsFfmpeg: bundled ${to.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)} MB of FFmpeg")
    }
}

/**
 * Chrome's own first-run reads `initial_preferences` beside the executable. Without it a fresh
 * profile can leave a Chrome shortcut on the desktop and the Start menu — traces of the playback
 * engine Valen carries, which is nobody's to see. The distribution flags turn every one of those
 * off; `--no-first-run` on the launch line skips the welcome, this skips the shortcuts.
 */
fun writeNoShortcutPreferences(dir: File) {
    File(dir, "initial_preferences").writeText(
        """
        {
          "distribution": {
            "skip_first_run_ui": true,
            "create_all_shortcuts": false,
            "do_not_create_desktop_shortcut": true,
            "do_not_create_quick_launch_shortcut": true,
            "do_not_create_taskbar_shortcut": true,
            "do_not_launch_chrome": true,
            "make_chrome_default": false,
            "make_chrome_default_for_user": false
          }
        }
        """.trimIndent(),
    )
}

compose.desktop {
    application {
        mainClass = "app.valen.desktop.MainKt"
        // XWayland on a tiling compositor leaves AWT's content window at the size it was created
        // with (see tellAwtWhenTheWindowManagerDoesNotReparent in Main.kt). Reaching that switch
        // means opening the package that holds it; the two properties are the companion
        // workaround from the same upstream report (Gitnuro #333) and cost nothing elsewhere.
        jvmArgs += listOf(
            // AWT's non-reparenting switch is X11's: the flag and the package it opens are only
            // added on a Linux host.
            *if (onLinuxHost) arrayOf("--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED") else emptyArray(),
            "-Dsun.awt.noerasebackground=true",
            "-Dsun.java2d.pmoffscreen=false",
            // Memory. The JVM's defaults are sized for a server: a heap allowed a quarter of the
            // machine's RAM that is kept at its peak once grown, and a collector thread per core
            // with its own bookkeeping. A player's heap stays under 100 MB (measured with a song
            // and its lyrics playing). G1 gives unused heap back to the system after 5 s at rest,
            // keeps at most 30 % of it free, and two collector threads are plenty.
            // Resident memory: 455 MB → 396 MB in the same capture, and it no longer creeps.
            "-XX:+UseG1GC",
            "-Xmx1g",
            "-XX:G1PeriodicGCInterval=5000",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=30",
            "-XX:ParallelGCThreads=2",
            "-XX:ConcGCThreads=1",
            "-XX:+UseStringDeduplication",
        )
        nativeDistributions {
            // A Windows host makes the installer `.exe`; a Linux host the .deb and the AppImage.
            // Asking for a format this host cannot build fails the build, so neither list is
            // offered the other's formats.
            targetFormats(
                *(if (onWindowsHost) arrayOf(TargetFormat.Exe) else arrayOf(TargetFormat.Deb, TargetFormat.AppImage)),
            )
            packageName = "Valen"
            // jpackage takes numbers only; the full version (a pre-release's too) is ValenBuild's.
            // Three here because Compose's own check accepts no more; the tasks that call jpackage
            // are given the four-part version below, which is what Windows' MSI needs.
            packageVersion = valenVersion.substringBefore('-')
            description = "A music player for Spotify, YouTube Music and SoundCloud"
            // dbus-java reads the uid with com.sun.security.auth.module.UnixSystem; the
            // trimmed runtime Compose builds leaves jdk.security.auth out, and MPRIS then
            // fails with "No session bus: com/sun/security/auth/module/UnixSystem".
            // The Chrome launcher probes the DevTools port with java.net.http, which the
            // trimmed runtime leaves out too (NoClassDefFoundError: java/net/http/HttpClient).
            // java.sql is the JVM's own reader of a browser's cookie store.
            modules("jdk.security.auth", "java.net.http", "java.sql")
            vendor = "Valen"
            copyright = "© 2026 Valen contributors. GPL-3.0-only."
            licenseFile.set(rootProject.file("LICENSE"))
            // The bundled playback engine, picked up by `compose.application.resources.dir`.
            appResourcesRootDir.set(layout.buildDirectory.dir("appResources"))
            linux {
                iconFile.set(project.file("src/main/resources/valen.png"))
                // Without these the entry says Categories=Unknown and no menu shows it.
                // One token only: Compose writes it into both the .desktop Categories and the
                // Debian Section field, and a section list there is not a valid control field.
                appCategory = "AudioVideo"
                menuGroup = "AudioVideo"
                debMaintainer = "Valen contributors"
                // Debian sorts "~" before anything, so 1.0.0~alpha.2 < 1.0.0~beta.1 < 1.0.0: apt sees each
                // test build as newer than the last, and the release as newer than all of them.
                debPackageVersion = valenVersion.replace('-', '~')
                shortcut = true
            }
            windows {
                iconFile.set(layout.buildDirectory.file("icons/valen.ico"))
                menu = true
                menuGroup = "Valen"
                shortcut = true
                dirChooser = true
                // One identity for the installer: an upgrade replaces the installed copy instead
                // of standing beside it. Must never change.
                upgradeUuid = "0a9a5b64-2c4e-4f2b-9d8a-6f0f4d1c7a51"
            }
        }
    }
}

// The icon, the browser and FFmpeg have to exist before jpackage reads the package's inputs.
// Compose gathers the application resources in `prepareAppResources`, so that is where those
// folders have to be ready — as one of its inputs, which both orders the tasks and makes a freshly
// staged bundle rebuild the package (a plain `dependsOn` left the old image in place).
tasks.matching { it.name == "prepareAppResources" }.configureEach {
    inputs.files(stageWindowsBrowser).withPropertyName("bundledBrowser")
    inputs.files(stageWindowsFfmpeg).withPropertyName("bundledFfmpeg")
}
tasks.matching { it.name == "createDistributable" || it.name == "packageExe" || it.name == "packageMsi" }
    .configureEach { dependsOn(windowsIcon, stageWindowsBrowser, stageWindowsFfmpeg) }

// Windows' MSI removes the installed copy on an update only when the new ProductVersion is newer,
// and three numbers leave every alpha at 1.0.0: nothing is removed, a second "Valen 1.0.0" stands
// beside the first, and the launcher — an equal-version versioned file — is left as it was.
// jpackage and the MSI carry four (the fourth is the stage's rank, core's
// ValenVersion.installerVersion); Compose's own check accepts three, so the DSL keeps three and the
// tasks that call jpackage are given four. The app image is one of them: the launcher's version
// resource is written there, and the MSI takes each file's version from the file itself.
if (onWindowsHost) {
    afterEvaluate {
        tasks.withType(AbstractJPackageTask::class.java).configureEach {
            packageVersion.set(valenInstallerVersion)
        }
    }
}
