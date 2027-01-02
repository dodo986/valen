/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable

/** How Valen filters local audio directories when browsing and indexing this device. */
@Serializable
enum class FolderFilterMode(val label: String) {
    /** Scan everything except folders in [FolderFilterPrefs.excludedFolders]. */
    BLACKLIST("Exclude folders"),
    /** Only scan folders inside [FolderFilterPrefs.includedFolders]. */
    WHITELIST("Include only selected"),
}

@Serializable
data class FolderFilterPrefs(
    val mode: FolderFilterMode = FolderFilterMode.BLACKLIST,
    val includedFolders: List<String> = emptyList(),
    val excludedFolders: List<String> = DEFAULT_EXCLUDED_NAMES,
) {
    /**
     * Checks whether a directory [path] (and its leaf name [folderName]) is allowed under this filter.
     * Supports both full absolute paths and case-insensitive folder-name rules (e.g. "WhatsApp Audio").
     */
    fun allows(path: String, folderName: String = path.substringAfterLast('/').substringAfterLast('\\')): Boolean {
        val normPath = normalize(path)
        val normName = folderName.lowercase()
        return when (mode) {
            FolderFilterMode.BLACKLIST -> {
                excludedFolders.none { rule -> matchesRule(normPath, normName, rule) }
            }
            FolderFilterMode.WHITELIST -> {
                if (includedFolders.isEmpty()) return true
                includedFolders.any { rule -> matchesRule(normPath, normName, rule) }
            }
        }
    }

    /** True if [path] is an ancestor of an included whitelist folder so navigation can still reach it. */
    fun isAncestorOfIncluded(path: String): Boolean {
        if (mode != FolderFilterMode.WHITELIST || includedFolders.isEmpty()) return false
        val norm = normalize(path)
        return includedFolders.any { rule ->
            val r = normalize(rule)
            r.startsWith("$norm/") || r == norm
        }
    }

    companion object {
        val DEFAULT_EXCLUDED_NAMES: List<String> = listOf(
            "Alarms",
            "Notifications",
            "Ringtones",
            "WhatsApp Audio",
            "WhatsApp Voice Notes",
            "Recordings",
            "Call",
            ".thumbnails",
        )

        private fun normalize(p: String): String =
            p.replace('\\', '/').trimEnd('/').lowercase()

        private fun matchesRule(normPath: String, normName: String, rawRule: String): Boolean {
            val r = normalize(rawRule)
            if (r.isEmpty()) return false
            if ('/' in r) {
                return normPath == r || normPath.startsWith("$r/")
            }
            return normName == r || normPath.endsWith("/$r") || "/$r/" in normPath
        }
    }
}

/** One directory in the local folder-tree browser. */
data class FolderSummary(
    val path: String,
    val name: String,
    val directTrackCount: Int,
    val subfolderCount: Int,
    val totalTrackCount: Int,
    val coverUrl: String? = null,
    val coverUrls: List<String> = listOfNotNull(coverUrl),
    val excluded: Boolean = false,
)

/** Contents of an opened folder in the local folder-tree browser. */
data class FolderListing(
    val path: String,
    val name: String,
    val parentPath: String?,
    val subfolders: List<FolderSummary>,
    val tracks: List<Track>,
)

/** Browses local folders in a true nested directory hierarchy while honoring [FolderFilterPrefs]. */
interface LocalFolderCatalog {
    suspend fun rootFolders(filter: FolderFilterPrefs): List<FolderSummary>
    suspend fun listFolder(path: String, filter: FolderFilterPrefs): FolderListing
    suspend fun collectTracks(path: String, recursive: Boolean, filter: FolderFilterPrefs): List<Track>
}
