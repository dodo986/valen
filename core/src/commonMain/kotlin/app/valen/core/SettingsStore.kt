/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.io.File
import kotlinx.serialization.json.Json

/**
 * Persistence is given to us by the platform (a file on both): core stays free of platform-specific
 * roots so the same module serves Android and desktop.
 */
class SettingsStore private constructor(
    private val file: SafeJsonFile?,
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {
    constructor(
        read: () -> String?,
        write: (String) -> Unit,
    ) : this(file = null, read = read, write = write)

    constructor(file: File) : this(file = SafeJsonFile(file), read = { null }, write = {})

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        coerceInputValues = true
    }

    private fun decode(text: String): AppSettings =
        json.decodeFromString<AppSettings>(text).let { s ->
            s.copy(
                favouriteSongs = s.favouriteSongs.map(Track::withLargestArtwork),
                session = s.session?.let { saved ->
                    saved.copy(
                        queue = saved.queue.map(Track::withLargestArtwork),
                        unshuffled = saved.unshuffled?.map(Track::withLargestArtwork),
                    )
                },
            )
        }

    fun load(): AppSettings {
        val target = file
        if (target != null) return target.load(::decode) { AppSettings() }
        return runCatching { read()?.let(::decode) }.getOrNull() ?: AppSettings()
    }

    fun save(settings: AppSettings) {
        val encoded = json.encodeToString(settings)
        val target = file
        if (target != null) {
            runCatching { target.save(encoded) }.onFailure {
                System.err.println("valen: could not save ${target.file.name}: ${it.message}")
            }
        } else {
            runCatching { write(encoded) }
        }
    }
}
