/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/** Supported keyless external playlist/album link sources beyond Valen's native playback providers. */
enum class ExternalPlaylistHost(val label: String) {
    APPLE_MUSIC("Apple Music"),
    DEEZER("Deezer"),
}

data class ExternalPlaylistRef(
    val host: ExternalPlaylistHost,
    val id: String,
    val kind: String,
    val url: String,
)

/** Reads public playlist/album tracklists from external services for cross-provider matching. */
interface ExternalPlaylistReader {
    suspend fun read(ref: ExternalPlaylistRef): ReadPlaylist
}

/** Parses keyless public Apple Music and Deezer playlist/album URLs. */
fun parseExternalPlaylistLink(input: String): ExternalPlaylistRef? {
    val text = input.trim()
    if (text.isEmpty()) return null
    val url = if (text.startsWith("http://", true) || text.startsWith("https://", true)) text else "https://$text"
    val schemeEnd = url.indexOf("://")
    if (schemeEnd < 0) return null
    val rest = url.substring(schemeEnd + 3)
    val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        .lowercase()
        .removePrefix("www.")
        .removePrefix("m.")
    val path = rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
    val segments = path.split('/').filter { it.isNotEmpty() }

    return when (host) {
        "music.apple.com" -> {
            // /<storefront>/playlist/<slug>/<pl.id> or /<storefront>/album/<slug>/<id>
            val plIdx = segments.indexOf("playlist")
            if (plIdx >= 0 && plIdx + 2 < segments.size) {
                val id = segments.last()
                ExternalPlaylistRef(ExternalPlaylistHost.APPLE_MUSIC, id, "playlist", url)
            } else {
                val alIdx = segments.indexOf("album")
                if (alIdx >= 0 && alIdx + 1 < segments.size) {
                    val id = segments.last()
                    ExternalPlaylistRef(ExternalPlaylistHost.APPLE_MUSIC, id, "album", url)
                } else null
            }
        }
        "deezer.com" -> {
            // /playlist/<id> or /<lang>/playlist/<id> or /album/<id>
            val plIdx = segments.indexOf("playlist")
            if (plIdx >= 0 && plIdx + 1 < segments.size) {
                val id = segments[plIdx + 1].takeIf { it.all(Char::isDigit) } ?: return null
                ExternalPlaylistRef(ExternalPlaylistHost.DEEZER, id, "playlist", url)
            } else {
                val alIdx = segments.indexOf("album")
                if (alIdx >= 0 && alIdx + 1 < segments.size) {
                    val id = segments[alIdx + 1].takeIf { it.all(Char::isDigit) } ?: return null
                    ExternalPlaylistRef(ExternalPlaylistHost.DEEZER, id, "album", url)
                } else null
            }
        }
        else -> null
    }
}
