/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.AppSettings
import app.valen.core.ColorPreset
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.ListeningLog
import app.valen.core.Playlist
import app.valen.core.PlaylistSource
import app.valen.core.ProviderId
import app.valen.core.SyncPlatform
import app.valen.core.SyncPrefs
import app.valen.core.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.ServerSocket
import java.net.Socket

class SyncCryptoAndMergeTest {

    private fun track(id: String, title: String = "Song $id", artist: String = "Artist $id", provider: ProviderId = ProviderId.YOUTUBE_MUSIC) =
        Track(provider = provider, id = id, title = title, artist = artist, durationMs = 200_000L)

    @Test
    fun `encrypted pairing and returning peer reconnect succeed over TCP and reject wrong or revoked keys`(): Unit = runBlocking {
        val pairSecret = SyncCrypto.randomBytes(32)
        val serverId = SyncCrypto.newDeviceId()
        val clientId = SyncCrypto.newDeviceId()
        var derivedKey: ByteArray? = null

        ServerSocket(0).use { server ->
            val port = server.localPort
            // 1. Pairing handshake + encrypted frame exchange (small raw + large gzipped)
            val serverJob = async(Dispatchers.IO) {
                val s = server.accept()
                EncryptedChannel.serverHandshake(
                    socket = s,
                    localDeviceId = serverId,
                    localDeviceName = "Desktop",
                    localPlatform = SyncPlatform.DESKTOP,
                    activePairSecret = { pairSecret },
                    pairedKeyLookup = { null },
                )
            }
            val clientSocket = Socket("127.0.0.1", port)
            val clientIdRes = EncryptedChannel.clientHandshake(
                socket = clientSocket,
                localDeviceId = clientId,
                localDeviceName = "Pixel",
                localPlatform = SyncPlatform.ANDROID,
                expectedServerId = serverId,
                secretBytes = pairSecret,
                isNewPairing = true,
            )
            val serverIdRes = serverJob.await()
            assertArrayEquals(clientIdRes.persistentSharedKey, serverIdRes.persistentSharedKey)
            derivedKey = clientIdRes.persistentSharedKey

            // Small frame + large compressible JSON frame
            clientIdRes.channel.sendText("hello-small")
            assertEquals("hello-small", serverIdRes.channel.receiveText())
            val bigPayload = "valen-sync-data-".repeat(500)
            serverIdRes.channel.sendText(bigPayload)
            assertEquals(bigPayload, clientIdRes.channel.receiveText())

            clientIdRes.channel.close()
            serverIdRes.channel.close()

            // 2. Returning peer reconnect with derived key
            val serverJob2 = async(Dispatchers.IO) {
                val s = server.accept()
                EncryptedChannel.serverHandshake(
                    socket = s,
                    localDeviceId = serverId,
                    localDeviceName = "Desktop",
                    localPlatform = SyncPlatform.DESKTOP,
                    activePairSecret = { null },
                    pairedKeyLookup = { id -> if (id == clientId) derivedKey else null },
                )
            }
            val clientSocket2 = Socket("127.0.0.1", port)
            val reconnected = EncryptedChannel.clientHandshake(
                socket = clientSocket2,
                localDeviceId = clientId,
                localDeviceName = "Pixel",
                localPlatform = SyncPlatform.ANDROID,
                expectedServerId = serverId,
                secretBytes = derivedKey,
                isNewPairing = false,
            )
            val server2 = serverJob2.await()
            assertFalse(reconnected.isNewPairing)
            reconnected.channel.sendText("reconnect-ok")
            assertEquals("reconnect-ok", server2.channel.receiveText())
            reconnected.channel.close()
            server2.channel.close()

            // 3. Revoked peer returns explicit PEER_REVOKED
            val serverJob3 = async(Dispatchers.IO) {
                val s = server.accept()
                runCatching {
                    EncryptedChannel.serverHandshake(
                        socket = s,
                        localDeviceId = serverId,
                        localDeviceName = "Desktop",
                        localPlatform = SyncPlatform.DESKTOP,
                        activePairSecret = { null },
                        pairedKeyLookup = { null },
                    )
                }.also { s.close() }
            }
            val clientSocket3 = Socket("127.0.0.1", port)
            val ex = assertThrows(SyncHandshakeException::class.java) {
                EncryptedChannel.clientHandshake(
                    socket = clientSocket3,
                    localDeviceId = clientId,
                    localDeviceName = "Pixel",
                    localPlatform = SyncPlatform.ANDROID,
                    expectedServerId = serverId,
                    secretBytes = derivedKey,
                    isNewPairing = false,
                )
            }
            assertEquals(SyncHandshakeException.ErrorCode.PEER_REVOKED, ex.code)
            clientSocket3.close()
            serverJob3.await()
        }
    }

    @Test
    fun `CRDT listening ledger merges offline plays without ever double counting`() {
        val now = 1_750_000_000_000L
        val songA = track("a", "Around the World", "Daft Punk")
        val songB = track("b", "Veridis Quo", "Daft Punk")

        var desktopLog = ListeningLog()
        desktopLog = SyncMerger.applyLocalIncrement(desktopLog, songA, 60_000L, true, "Mix", false, now)
        desktopLog = SyncMerger.applyLocalSkip(desktopLog, songB)

        var phoneLog = ListeningLog()
        phoneLog = SyncMerger.applyLocalIncrement(phoneLog, songA, 90_000L, true, null, false, now + 10_000L)
        phoneLog = SyncMerger.applyLocalIncrement(phoneLog, songB, 45_000L, true, null, true, now + 20_000L)

        val ledgerA = mapOf("desktop" to desktopLog)
        val ledgerB = mapOf("phone" to phoneLog)

        val merged1 = SyncMerger.mergeListeningLedgers(ledgerA, ledgerB)
        // Re-merging repeatedly in opposite orders MUST be strictly idempotent!
        val merged2 = SyncMerger.mergeListeningLedgers(merged1, ledgerA)
        val merged3 = SyncMerger.mergeListeningLedgers(ledgerB, merged2)
        val merged4 = SyncMerger.mergeListeningLedgers(merged3, merged1)

        assertEquals(merged1, merged4)
        val materialized = SyncMerger.materializeListeningLog(merged4, todayEpochDay = now / 86_400_000L)
        assertEquals(195_000L, materialized.totalMs)
        assertEquals(3, materialized.plays)
        assertEquals(150_000L, materialized.songs[songA.key]?.ms)
        assertEquals(2, materialized.songs[songA.key]?.plays)
        assertEquals(45_000L, materialized.songs[songB.key]?.genMs)
        assertEquals(1, materialized.skips[songB.key])
    }

    @Test
    fun `liked songs and playlists merge concurrent adds, unlikes, sourceKey dedupe, and tombstones`() {
        val t1 = track("1")
        val t2 = track("2")
        val t3 = track("3")
        val now = 1_750_000_000_000L

        // Offline likes on both devices + unlike on phone
        val desktopLikes = mapOf(
            t1.key to LwwSetEntry(true, now - 5_000, "desktop", t1),
            t2.key to LwwSetEntry(true, now - 4_000, "desktop", t2),
        )
        val phoneLikes = mapOf(
            t1.key to LwwSetEntry<Track>(false, now - 1_000, "phone", null), // unliked more recently
            t3.key to LwwSetEntry(true, now - 2_000, "phone", t3),
        )
        val mergedLikes = SyncMerger.mergeLwwSet(desktopLikes, phoneLikes, now)

        // Same Spotify playlist imported independently with different local IDs -> deduplicated by sourceKey!
        val source = PlaylistSource(ProviderId.SPOTIFY, "sp123", "https://open.spotify.com/playlist/sp123")
        val desktopPlaylists = mapOf(
            "pl-desktop-1" to SyncPlaylistRecord(
                id = "pl-desktop-1",
                sourceKey = source.key,
                playlist = Playlist("pl-desktop-1", "Gym", listOf(t1, t2), addedAt = 100L, source = source, added = listOf(t2)),
                updatedAtMs = now - 3_000,
                deviceId = "desktop",
            ),
            "pl-deleted" to SyncPlaylistRecord(
                id = "pl-deleted",
                playlist = Playlist("pl-deleted", "Old Mix", listOf(t1), addedAt = 50L),
                updatedAtMs = now - 10_000,
                deviceId = "desktop",
            ),
        )
        val phonePlaylists = mapOf(
            "pl-phone-9" to SyncPlaylistRecord(
                id = "pl-phone-9",
                sourceKey = source.key,
                playlist = Playlist("pl-phone-9", "Gym", listOf(t1, t3), addedAt = 120L, source = source, added = listOf(t3)),
                updatedAtMs = now - 1_000,
                deviceId = "phone",
            ),
            "pl-deleted" to SyncPlaylistRecord(
                id = "pl-deleted",
                playlist = null,
                updatedAtMs = now - 10_000,
                deletedAtMs = now - 500, // deleted on phone
                deviceId = "phone",
            ),
        )
        val mergedPlaylists = SyncMerger.mergePlaylists(desktopPlaylists, phonePlaylists, now)
        val materialized = SyncMerger.materializePlaylists(mergedLikes, mergedPlaylists, emptyMap())

        val liked = materialized.firstOrNull { it.id == LIKED_PLAYLIST_ID }
        assertNotNull(liked)
        assertEquals(listOf(t3.key, t2.key), liked!!.tracks.map { it.key })

        val nonLiked = materialized.filterNot { it.isLiked }
        assertEquals(1, nonLiked.size, "Duplicate sourced playlist must merge and tombstoned playlist must stay deleted")
        val gymTracks = nonLiked.first().tracks.map { it.key }.toSet()
        assertTrue(t1.key in gymTracks && t2.key in gymTracks && t3.key in gymTracks)
    }

    @Test
    fun `profile merge protects real profile from fresh blank defaults and honors sync preference toggles`() {
        val now = 1_750_000_000_000L
        val desktopProfile = SyncedProfileState(
            profileName = LwwValue("Bade", now - 1000, "desktop"),
            colorPreset = LwwValue(ColorPreset.EMERALD, now - 1000, "desktop"),
            lyrics = LwwValue(true, now - 1000, "desktop"),
        )
        val freshPhoneProfile = SyncedProfileState(
            profileName = LwwValue("", 0L, "phone"),
        )
        val merged = SyncMerger.mergeProfile(freshPhoneProfile, desktopProfile, now)
        assertEquals("Bade", merged.profileName?.value)

        // When syncAppearance = false, local colorPreset stays untouched while profileName still syncs
        val applied = SyncMerger.applyProfileToSettings(
            current = AppSettings(colorPreset = ColorPreset.VALEN_PINK, lyrics = false),
            merged = merged,
            prefs = SyncPrefs(syncAppearance = false, syncPlaybackPrefs = true),
            localAssetsByHash = emptyMap(),
        )
        assertEquals("Bade", applied.profileName)
        assertEquals(ColorPreset.VALEN_PINK, applied.colorPreset)
        assertEquals(true, applied.lyrics)
    }

    @Test
    fun `asset verification rejects mismatched SHA-256 and saves valid image cleanly`(@TempDir tempDir: File) {
        val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val realHash = SyncCrypto.sha256Hex(bytes)
        val fakeHash = "0".repeat(64)

        assertNull(SyncMerger.saveSyncedAsset(tempDir, fakeHash, "png", bytes))
        assertNull(SyncMerger.saveSyncedAsset(tempDir, "../escape", "png", bytes))
        val savedUri = SyncMerger.saveSyncedAsset(tempDir, realHash, "png", bytes)
        assertNotNull(savedUri)
        val described = SyncMerger.describeLocalFileAsset(savedUri)
        assertNotNull(described)
        assertEquals(realHash, described!!.first.sha256)
    }
}
