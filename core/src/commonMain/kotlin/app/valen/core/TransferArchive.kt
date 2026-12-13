/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

interface BackupController {
    val defaultArchive: File
    suspend fun exportBackup(): Result<File>
    suspend fun restoreBackup(file: File = defaultArchive): Result<Int>
}

class FileBackupController(
    private val configDir: File,
    private val dataDir: File,
    override val defaultArchive: File,
) : BackupController {
    override suspend fun exportBackup(): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            TransferArchive.exportZip(defaultArchive, configDir, dataDir)
            defaultArchive
        }
    }

    override suspend fun restoreBackup(file: File): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            TransferArchive.restoreZip(file, configDir, dataDir)
        }
    }
}

/**
 * Safe backup/restore `.zip` archive of playlists, listening stats/recap/taste, and sanitized settings.
 * Auth tokens, cookies, session keys, and scrobble secrets are always stripped on export and
 * never overwritten on restore.
 */
object TransferArchive {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val SENSITIVE_KEYS = setOf(
        "token", "tokens", "cookie", "cookies", "auth", "session", "sessionKey",
        "apiKey", "apiSecret", "password", "secret", "refreshToken", "accessToken",
    )

    fun sanitizeSettingsJson(rawJson: String): String {
        val parsed = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return rawJson
        val cleaned = buildJsonObject {
            for ((k, v) in parsed) {
                if (k !in SENSITIVE_KEYS && !k.contains("token", true) && !k.contains("secret", true) && !k.contains("cookie", true)) {
                    put(k, v)
                }
            }
        }
        return json.encodeToString(JsonObject.serializer(), cleaned)
    }

    fun exportZip(targetZip: File, configDir: File, dataDir: File): Int {
        targetZip.parentFile?.mkdirs()
        var entries = 0
        val candidates = listOf(
            "playlists.json" to File(dataDir, "playlists.json"),
            "listening.json" to File(dataDir, "listening.json"),
            "settings.json" to File(configDir, "settings.json"),
        )
        ZipOutputStream(targetZip.outputStream().buffered()).use { zos ->
            for ((name, file) in candidates) {
                if (!file.exists()) continue
                val content = if (name == "settings.json") {
                    sanitizeSettingsJson(file.readText())
                } else {
                    file.readText()
                }
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                entries++
            }
        }
        return entries
    }

    fun restoreZip(sourceZip: File, configDir: File, dataDir: File): Int {
        var restored = 0
        ZipInputStream(sourceZip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfterLast('/')
                val target = when (name) {
                    "playlists.json" -> File(dataDir, "playlists.json")
                    "listening.json" -> File(dataDir, "listening.json")
                    "settings.json" -> File(configDir, "settings.json")
                    else -> null
                }
                if (target != null && !entry.isDirectory) {
                    val raw = zis.readBytes().toString(Charsets.UTF_8)
                    val safe = if (name == "settings.json") sanitizeSettingsJson(raw) else raw
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, "${target.name}.tmp")
                    tmp.writeText(safe)
                    tmp.renameTo(target)
                    restored++
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return restored
    }
}
