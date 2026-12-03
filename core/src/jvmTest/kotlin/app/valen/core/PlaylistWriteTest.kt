/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PlaylistWriteTest {
    private val song = Track(ProviderId.SPOTIFY, "one", "Paper stars", "Night Drive", durationMs = 180_000)
    private val copy = song.copy(provider = ProviderId.YOUTUBE_MUSIC, id = "copy")
    private val link = PlaylistLink(ProviderId.YOUTUBE_MUSIC, "PLone", "https://music.youtube.com/playlist?list=PLone")
    private class Catalog(override val provider: ProviderId = ProviderId.YOUTUBE_MUSIC) : PlaylistCatalog {
        var songs = listOf<Track>()
        var name = "Cloud"
        var reads = 0
        var writes = 0
        var removals = 0
        var renames = 0
        var creations = 0
        var fail = false
        var failMessage = "Forbidden"
        var beforeWrite: suspend () -> Unit = {}
        override suspend fun playlists() = emptyList<PlaylistRef>()
        override suspend fun read(link: PlaylistLink): ReadPlaylist {
            reads++
            return ReadPlaylist(name, songs, link = link)
        }
        override suspend fun addTrack(link: PlaylistLink, track: Track) {
            writes++
            beforeWrite()
            check(!fail) { failMessage }
            songs = songs + track
        }
        override suspend fun removeTrack(link: PlaylistLink, track: Track) {
            removals++
            beforeWrite()
            check(!fail) { failMessage }
            songs = songs.filterNot { it.key == track.key }
        }
        override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
            renames++
            beforeWrite()
            check(!fail) { failMessage }
            this.name = name
        }
        override suspend fun createPlaylist(name: String): PlaylistLink {
            creations++
            beforeWrite()
            check(!fail) { failMessage }
            this.name = name
            return PlaylistLink(provider, "PLcreated", "https://music.youtube.com/playlist?list=PLcreated")
        }
    }
    private fun library() = PlaylistLibrary(PlaylistStore({ null }, {}))
    private fun manager(library: PlaylistLibrary, catalog: Catalog, connected: Boolean = true, found: List<Track> = listOf(copy)) =
        PlaylistManager(library, listOf(catalog), { provider, _, _ ->
            assertEquals(ProviderId.YOUTUBE_MUSIC, provider)
            found
        }, { true }, connected = { connected })
    private suspend fun cloud(library: PlaylistLibrary) = library.add("Cloud", emptyList(), PlaylistSource(link.provider, link.playlistId, link.url))

    @Test fun `cross-service addition writes the matched recording then saves it locally`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val catalog = Catalog()
        catalog.beforeWrite = { assertTrue(library.get(list.id)!!.tracks.isEmpty()) }
        val manager = manager(library, catalog)
        assertTrue(manager.addTrack(list, song) is PlaylistAddResult.Added)
        assertEquals(listOf(copy), catalog.songs)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
        manager.refresh(list.id)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
    }

    @Test fun `a lost reply is reconciled on retry without a second remote append`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val catalog = Catalog().apply {
            beforeWrite = { songs = songs + copy; error("Reply lost after committing") }
        }
        val manager = manager(library, catalog)
        assertTrue(manager.addTrack(list, song) is PlaylistAddResult.Failed)
        assertTrue(library.get(list.id)!!.tracks.isEmpty())
        assertTrue(manager.addTrack(list, song) is PlaylistAddResult.Added)
        assertEquals(1, catalog.writes)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
        assertEquals(copy, manager.trackIn(library.get(list.id)!!, song))
    }

    @Test fun `a playlist deleted during a remote addition is not recreated locally`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val catalog = Catalog().apply { beforeWrite = { library.remove(list.id) } }
        val result = manager(library, catalog).addTrack(list, song)
        assertTrue(result is PlaylistAddResult.Failed)
        assertNull(library.get(list.id))
        assertEquals(listOf(copy), catalog.songs)
    }

    @Test fun `sign out permission errors and mismatches never silently add locally`() = runBlocking {
        for (mode in listOf("signed out", "forbidden", "mismatch")) {
            val library = library()
            val list = cloud(library)
            val catalog = Catalog().apply { fail = mode == "forbidden" }
            val manager = manager(library, catalog, mode != "signed out", if (mode == "mismatch") listOf(copy.copy(artist = "Someone else")) else listOf(copy))
            assertTrue(manager.addTrack(list, song) is PlaylistAddResult.Failed)
            assertTrue(library.get(list.id)!!.tracks.isEmpty())
            assertEquals(if (mode == "forbidden") 1 else 0, catalog.writes)
        }
    }

    @Test fun `two concurrent taps and a repeated add never append the same song twice`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val catalog = Catalog()
        val manager = manager(library, catalog)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        catalog.beforeWrite = { entered.complete(Unit); release.await() }
        val a = async { manager.addTrack(list, song) }
        entered.await()
        val b = async { manager.addTrack(list, song) }
        release.complete(Unit)
        assertTrue(a.await() is PlaylistAddResult.Added)
        assertTrue(b.await() is PlaylistAddResult.Added)
        assertEquals(1, catalog.writes)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
    }

    @Test fun `an already present remote song is saved without sending a mutation`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val catalog = Catalog().apply { songs = listOf(copy) }
        assertTrue(manager(library, catalog).addTrack(list, song) is PlaylistAddResult.Added)
        assertEquals(0, catalog.writes)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
    }

    @Test fun `local playlists and mixes do not write to a service`() = runBlocking {
        val library = library()
        val list = library.create("Local")
        val catalog = Catalog()
        assertTrue(manager(library, catalog, connected = false).addTrack(list, song) is PlaylistAddResult.Added)
        assertEquals(listOf(song), library.get(list.id)!!.tracks)
        assertEquals(0, catalog.writes)
    }

    @Test fun `an account playlist is persisted only after the remote addition succeeds`() = runBlocking {
        val library = library()
        val catalog = Catalog()
        val manager = manager(library, catalog)
        val opened = manager.openAccountPlaylist(PlaylistRef("Cloud", link = link)) as ImportResult.Imported
        assertTrue(library.playlists.value.isEmpty())
        assertTrue(manager.addTrack(opened.playlist, song) is PlaylistAddResult.Added)
        assertEquals(listOf(copy), library.playlists.value.single().tracks)
        assertEquals(listOf(copy), catalog.songs)
    }

    @Test fun `cancellation is propagated and does not save a local-only addition`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val entered = CompletableDeferred<Unit>()
        val catalog = Catalog().apply { beforeWrite = { entered.complete(Unit); CompletableDeferred<Unit>().await() } }
        val manager = manager(library, catalog)
        val job = launch { manager.addTrack(list, song) }
        entered.await()
        job.cancelAndJoin()
        assertTrue(library.get(list.id)!!.tracks.isEmpty())
    }

    @Test fun `adding to a live account ref reads the playlist only once`() = runBlocking {
        val library = library()
        val catalog = Catalog()
        val manager = manager(library, catalog)
        val result = manager.addTrack(PlaylistRef("Cloud", link = link), song)
        assertTrue(result is PlaylistAddResult.Added)
        assertEquals(1, catalog.reads)
        assertEquals(1, catalog.writes)
        assertEquals(listOf(copy), library.playlists.value.single().tracks)
    }

    @Test fun `saved SoundCloud playlists skip redundant full reads before addTrack`() = runBlocking {
        val library = library()
        val scLink = PlaylistLink(ProviderId.SOUNDCLOUD, "12", "https://soundcloud.com/test/sets/test")
        val scTrack = Track(ProviderId.SOUNDCLOUD, "2", "Paper stars", "Night Drive", durationMs = 180_000)
        val list = library.add("Cloud", emptyList(), PlaylistSource(scLink.provider, scLink.playlistId, scLink.url))
        val catalog = Catalog(ProviderId.SOUNDCLOUD)
        val manager = PlaylistManager(library, listOf(catalog), { _, _, _ -> emptyList() }, { true }, connected = { true })
        assertTrue(manager.addTrack(list, scTrack) is PlaylistAddResult.Added)
        assertEquals(0, catalog.reads)
        assertEquals(1, catalog.writes)
    }

    @Test fun `specific provider error explanations are surfaced instead of generic failure`() = runBlocking {
        val library = library()
        val list = cloud(library)
        val catalog = Catalog().apply {
            fail = true
            failMessage = "Only the owner can edit this SoundCloud playlist"
        }
        val result = manager(library, catalog).addTrack(list, song) as PlaylistAddResult.Failed
        assertEquals("Only the owner can edit this SoundCloud playlist", result.reason)
    }

    @Test fun `removing a song from a service playlist writes remotely before updating locally`() = runBlocking {
        val library = library()
        val catalog = Catalog().apply { songs = listOf(copy) }
        val list = library.add("Cloud", listOf(copy), PlaylistSource(link.provider, link.playlistId, link.url))
        val manager = manager(library, catalog)

        catalog.fail = true
        val failed = manager.removeTrack(list, song)
        assertTrue(failed is PlaylistRemoveResult.Failed)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
        assertEquals(listOf(copy), catalog.songs)

        catalog.fail = false
        val removed = manager.removeTrack(list, song)
        assertTrue(removed is PlaylistRemoveResult.Removed)
        assertTrue(library.get(list.id)!!.tracks.isEmpty())
        assertTrue(catalog.songs.isEmpty())
        assertEquals(2, catalog.removals)
    }

    @Test fun `renaming a service playlist writes remotely before updating locally`() = runBlocking {
        val library = library()
        val catalog = Catalog()
        val list = cloud(library)
        val manager = manager(library, catalog)

        catalog.fail = true
        assertTrue(manager.renamePlaylist(list, "Late night") is PlaylistRenameResult.Failed)
        assertEquals("Cloud", library.get(list.id)!!.name)

        catalog.fail = false
        val renamed = manager.renamePlaylist(list, "  Late night  ") as PlaylistRenameResult.Renamed
        assertEquals("Late night", renamed.playlist.name)
        assertEquals("Late night", library.get(list.id)!!.name)
        assertEquals("Late night", catalog.name)
        assertEquals(2, catalog.renames)
    }

    @Test fun `creating a playlist on a service persists locally only after remote creation succeeds`() = runBlocking {
        val library = library()
        val catalog = Catalog()
        val manager = manager(library, catalog)

        catalog.fail = true
        assertTrue(manager.createPlaylist("Road trip", ProviderId.YOUTUBE_MUSIC) is PlaylistCreateResult.Failed)
        assertTrue(library.playlists.value.isEmpty())

        catalog.fail = false
        val created = manager.createPlaylist("Road trip", ProviderId.YOUTUBE_MUSIC) as PlaylistCreateResult.Created
        assertEquals(ProviderId.YOUTUBE_MUSIC, created.provider)
        assertEquals("PLcreated", created.playlist.source?.playlistId)
        assertEquals(listOf(created.playlist), library.playlists.value)

        val local = manager(library, catalog, connected = false).createPlaylist("Local only", null) as PlaylistCreateResult.Created
        assertNull(local.provider)
        assertNull(local.playlist.source)
    }

    @Test fun `removing and renaming while signed out fail without mutating local library`() = runBlocking {
        val library = library()
        val list = library.add("Cloud", listOf(copy), PlaylistSource(link.provider, link.playlistId, link.url))
        val catalog = Catalog()
        val manager = manager(library, catalog, connected = false)
        assertTrue(manager.removeTrack(list, copy) is PlaylistRemoveResult.Failed)
        assertTrue(manager.renamePlaylist(list, "New name") is PlaylistRenameResult.Failed)
        assertEquals(listOf(copy), library.get(list.id)!!.tracks)
        assertEquals("Cloud", library.get(list.id)!!.name)
        assertEquals(0, catalog.removals)
        assertEquals(0, catalog.renames)
    }
}
