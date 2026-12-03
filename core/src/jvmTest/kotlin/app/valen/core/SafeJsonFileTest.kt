/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SafeJsonFileTest {

    @Serializable
    private data class Payload(val n: Int, val label: String)

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `subsequent saves rotate the previous valid primary into bak`(@TempDir dir: File) {
        val safe = SafeJsonFile(File(dir, "state.json"))
        safe.save("""{"n":1,"label":"first"}""")
        assertFalse(safe.backup.exists(), "first save has no prior file to back up")

        safe.save("""{"n":2,"label":"second"}""")
        assertTrue(safe.backup.isFile)
        assertEquals("""{"n":1,"label":"first"}""", safe.backup.readText())
        assertEquals(2, safe.load({ json.decodeFromString<Payload>(it) }, { Payload(0, "") }).n)
    }

    @Test
    fun `truncated or half-written primary recovers from bak and quarantines corrupt file`(@TempDir dir: File) {
        val target = File(dir, "state.json")
        val safe = SafeJsonFile(target)
        safe.save("""{"n":1,"label":"one"}""")
        safe.save("""{"n":2,"label":"two"}""")

        // Half-written primary (non-empty corrupt)
        target.writeText("""{"n":3,"label":""")
        val recovered = safe.load({ json.decodeFromString<Payload>(it) }, { Payload(-1, "default") })
        assertEquals(Payload(1, "one"), recovered)
        assertEquals("""{"n":1,"label":"one"}""", target.readText())
        val quarantined = dir.listFiles { _, name -> name.startsWith("state.json.corrupt-") }.orEmpty()
        assertEquals(1, quarantined.size)

        // 0-byte truncated primary recovers from bak without adding an empty quarantine file
        target.writeText("")
        val recoveredZero = safe.load({ json.decodeFromString<Payload>(it) }, { Payload(-1, "default") })
        assertEquals(Payload(1, "one"), recoveredZero)
        assertEquals("""{"n":1,"label":"one"}""", target.readText())

        // At most 3 corrupt quarantine files are kept
        repeat(4) { idx ->
            safe.save("""{"n":${idx + 10},"label":"ok"}""")
            target.writeText("{corrupt-$idx")
            safe.load({ json.decodeFromString<Payload>(it) }, { Payload(-1, "default") })
        }
        val capped = dir.listFiles { _, name -> name.startsWith("state.json.corrupt-") }.orEmpty()
        assertEquals(3, capped.size)
    }

    @Test
    fun `missing or corrupt primary with no bak recovers from valid tmp`(@TempDir dir: File) {
        val target = File(dir, "state.json")
        val safe = SafeJsonFile(target)
        safe.temp.writeText("""{"n":7,"label":"from-tmp"}""")

        val recovered = safe.load({ json.decodeFromString<Payload>(it) }, { Payload(-1, "default") })
        assertEquals(Payload(7, "from-tmp"), recovered)
        assertTrue(target.isFile)
        assertFalse(safe.temp.exists())
    }

    @Test
    fun `when both primary and bak fail decode both are quarantined and next save does not overwrite bak with corrupt`(@TempDir dir: File) {
        val target = File(dir, "state.json")
        val safe = SafeJsonFile(target)
        target.writeText("{broken-primary")
        safe.backup.writeText("{broken-backup")

        val loaded = safe.load({ json.decodeFromString<Payload>(it) }, { Payload(0, "default") })
        assertEquals(Payload(0, "default"), loaded)
        assertEquals(1, dir.listFiles { _, n -> n.startsWith("state.json.corrupt-") }.orEmpty().size)
        assertEquals(1, dir.listFiles { _, n -> n.startsWith("state.json.bak.corrupt-") }.orEmpty().size)

        // Saving after a corrupt primary must not replace bak with "{broken-primary"
        safe.save("""{"n":5,"label":"fresh"}""")
        assertEquals("{broken-backup", safe.backup.readText())
        assertEquals(Payload(5, "fresh"), safe.load({ json.decodeFromString<Payload>(it) }, { Payload(-1, "") }))
    }

    @Test
    fun `concurrent multi-threaded writes produce valid json without losing writes or throwing`(@TempDir dir: File) {
        val safe = SafeJsonFile(File(dir, "concurrent.json"))
        val threads = 8
        val iterations = 40
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())

        repeat(threads) { t ->
            pool.submit {
                try {
                    start.await()
                    repeat(iterations) { i ->
                        safe.save("""{"n":${t * 100 + i},"label":"t$t-$i"}""")
                    }
                } catch (e: Throwable) {
                    errors.add(e)
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdown()
        assertTrue(errors.isEmpty(), "unexpected write errors: $errors")

        val loaded = safe.load({ json.decodeFromString<Payload>(it) }, { Payload(-1, "bad") })
        assertTrue(loaded.n >= 0, "final file must decode cleanly")
    }

    @Test
    fun `file-backed stores recover from bak and tolerate unknown enum values`(@TempDir dir: File) {
        val settingsFile = File(dir, "settings.json")
        val settingsStore = SettingsStore(settingsFile)
        settingsStore.save(AppSettings(onboarded = true, profileName = "Valen", quality = AudioQuality.HIGH))
        settingsStore.save(AppSettings(onboarded = true, profileName = "Valen2", quality = AudioQuality.STANDARD))
        settingsFile.writeText("{truncated")

        val recoveredSettings = SettingsStore(settingsFile).load()
        assertTrue(recoveredSettings.onboarded)
        assertEquals("Valen", recoveredSettings.profileName)

        // Unknown enum value falls back to default field instead of failing the whole settings file
        settingsFile.writeText("""{"onboarded":true,"profileName":"Kept","quality":"LOSSLESS_FUTURE"}""")
        val coerced = SettingsStore(settingsFile).load()
        assertTrue(coerced.onboarded)
        assertEquals("Kept", coerced.profileName)
        assertEquals(AudioQuality.AUTO, coerced.quality)

        val playlistsFile = File(dir, "playlists.json")
        val playlistStore = PlaylistStore(playlistsFile)
        val track = Track(ProviderId.YOUTUBE_MUSIC, "abc", "Title", "Artist")
        playlistStore.save(listOf(Playlist(id = "p1", name = "Roadtrip", tracks = listOf(track))))
        playlistStore.save(listOf(Playlist(id = "p1", name = "Roadtrip 2", tracks = listOf(track))))
        Files.write(playlistsFile.toPath(), byteArrayOf())
        val recoveredLists = PlaylistStore(playlistsFile).load()
        assertEquals(1, recoveredLists.size)
        assertEquals("Roadtrip", recoveredLists.first().name)

        val listeningFile = File(dir, "listening.json")
        val listeningStore = ListeningStore(listeningFile)
        listeningStore.save(ListeningLog(since = 100L, totalMs = 42_000L, plays = 3))
        listeningStore.save(ListeningLog(since = 100L, totalMs = 99_000L, plays = 7))
        listeningFile.writeText("{\"since\":100,\"totalMs\":")
        val recoveredLog = ListeningStore(listeningFile).load()
        assertEquals(42_000L, recoveredLog.totalMs)
        assertEquals(3, recoveredLog.plays)
    }
}
