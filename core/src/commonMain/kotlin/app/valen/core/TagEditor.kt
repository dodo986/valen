/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/** Editable audio file metadata tags for local and downloaded files. */
data class EditableTags(
    val path: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val trackNumber: String = "",
    val discNumber: String = "",
    val year: String = "",
    val genre: String = "",
    val comment: String = "",
    val artworkUrl: String? = null,
    val newCoverBytes: ByteArray? = null,
    val removeCover: Boolean = false,
    val formatLabel: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EditableTags) return false
        return path == other.path && title == other.title && artist == other.artist &&
            album == other.album && albumArtist == other.albumArtist &&
            trackNumber == other.trackNumber && discNumber == other.discNumber &&
            year == other.year && genre == other.genre && comment == other.comment &&
            artworkUrl == other.artworkUrl && removeCover == other.removeCover &&
            formatLabel == other.formatLabel && newCoverBytes.contentEquals(other.newCoverBytes)
    }

    override fun hashCode(): Int {
        var r = path.hashCode()
        r = 31 * r + title.hashCode()
        r = 31 * r + artist.hashCode()
        r = 31 * r + album.hashCode()
        r = 31 * r + (newCoverBytes?.contentHashCode() ?: 0)
        return r
    }
}

/** One auto-tag match returned by MusicBrainz + Cover Art Archive. */
data class TagMatchCandidate(
    val title: String,
    val artist: String,
    val album: String? = null,
    val albumArtist: String? = null,
    val year: String? = null,
    val trackNumber: String? = null,
    val discNumber: String? = null,
    val genre: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val score: Int = 0,
    val source: String = "MusicBrainz",
)

/** Reads/writes audio tags on disk and looks up auto-tag matches from MusicBrainz. */
interface TagEditorController {
    suspend fun readTags(path: String): Result<EditableTags>
    suspend fun writeTags(tags: EditableTags): Result<Track>
    suspend fun lookupAutoTags(title: String, artist: String, durationMs: Long = 0L): Result<List<TagMatchCandidate>>
    suspend fun fetchCoverBytes(url: String): Result<ByteArray>
}
