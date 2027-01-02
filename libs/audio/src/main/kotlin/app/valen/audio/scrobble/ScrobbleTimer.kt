/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.scrobble

import app.valen.core.ScrobbleAccount
import app.valen.core.ScrobbleConfig
import app.valen.core.ScrobbleController
import app.valen.core.ScrobbleService
import app.valen.core.ScrobbleStatus
import app.valen.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.min

/**
 * Coordinates Last.fm / Libre.fm scrobbling:
 * - Now Playing notification on track start
 * - Scrobble threshold at 50% of track duration or 4 minutes (whichever comes first)
 * - Suppressed while [privateMode] is active
 * - Offline 50-track queue flushed on next successful network send
 */
class ScrobbleTimer(
    private val client: Audioscrobbler,
    private val configFile: File,
    private val queue: ScrobbleQueue,
    private val scope: CoroutineScope,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
) : ScrobbleController {

    private val json = Json { ignoreUnknownKeys = true }
    private val flushMutex = Mutex()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val ioSerial = Dispatchers.IO.limitedParallelism(1)

    private val _config = MutableStateFlow(loadConfig())
    override val config: StateFlow<ScrobbleConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(ScrobbleStatus(queuedCount = queue.size()))
    override val status: StateFlow<ScrobbleStatus> = _status.asStateFlow()

    private var activeKey: String? = null
    private var activeStartedSec: Long = 0L
    private var accumulatedMs: Long = 0L
    private var lastPositionMs: Long = 0L
    private var scrobbledCurrent = false
    private var nowPlayingSent = false

    override fun setEnabled(enabled: Boolean) {
        updateConfig { it.copy(enabled = enabled) }
    }

    override suspend fun signInWithPassword(
        service: ScrobbleService,
        username: String,
        password: String,
        apiKey: String,
        apiSecret: String,
    ): Result<ScrobbleAccount> {
        val result = client.getMobileSession(service, username, password, apiKey, apiSecret)
        result.onSuccess { account -> saveAccount(account) }
        return result
    }

    override suspend fun startTokenAuth(
        service: ScrobbleService,
        apiKey: String,
        apiSecret: String,
    ): Result<Pair<String, String>> = client.getToken(service, apiKey, apiSecret)

    override suspend fun finishTokenAuth(
        service: ScrobbleService,
        token: String,
        apiKey: String,
        apiSecret: String,
    ): Result<ScrobbleAccount> {
        val result = client.getSession(service, token, apiKey, apiSecret)
        result.onSuccess { account -> saveAccount(account) }
        return result
    }

    override suspend fun signInWithToken(
        service: ScrobbleService,
        token: String,
        serverUrl: String?,
    ): Result<ScrobbleAccount> {
        val result = client.signInWithToken(service, token, serverUrl)
        result.onSuccess { account -> saveAccount(account) }
        return result
    }

    override fun signOut(service: ScrobbleService) {
        updateConfig { cfg ->
            cfg.copy(accounts = cfg.accounts.filterNot { it.service == service })
        }
    }

    override fun onTrackStarted(track: Track) {
        activeKey = track.key
        activeStartedSec = nowSec()
        accumulatedMs = 0L
        lastPositionMs = 0L
        scrobbledCurrent = false
        nowPlayingSent = false
    }

    override fun onPlaybackState(track: Track?, isPlaying: Boolean, positionMs: Long, privateMode: Boolean) {
        if (track == null || privateMode) return
        val cfg = _config.value
        if (!cfg.enabled || cfg.accounts.isEmpty()) return

        if (track.key != activeKey) {
            onTrackStarted(track)
        }
        if (isPlaying && positionMs > lastPositionMs) {
            val delta = positionMs - lastPositionMs
            if (delta in 1L..10_000L) accumulatedMs += delta
        }
        lastPositionMs = positionMs

        if (!nowPlayingSent && isPlaying) {
            nowPlayingSent = true
            scope.launch(Dispatchers.IO) {
                cfg.accounts.forEach { acc ->
                    client.updateNowPlaying(
                        account = acc,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationSec = (track.durationMs / 1000L).toInt(),
                    )
                }
            }
        }

        if (!scrobbledCurrent && track.durationMs >= 30_000L) {
            val thresholdMs = min(track.durationMs / 2L, 4L * 60_000L)
            if (accumulatedMs >= thresholdMs) {
                scrobbledCurrent = true
                val started = activeStartedSec.takeIf { it > 0L } ?: nowSec()
                val entries = cfg.accounts.map { acc ->
                    QueuedScrobble(
                        service = acc.service,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationSec = (track.durationMs / 1000L).toInt(),
                        timestampSec = started,
                    )
                }
                // Update in-memory queue immediately and persist asynchronously off the playback loop
                entries.forEach { queue.enqueueInMemory(it) }
                _status.value = _status.value.copy(queuedCount = queue.size())
                scope.launch(ioSerial) { queue.persist() }
                flushQueue()
            }
        }
    }

    override fun flushQueue() {
        val cfg = _config.value
        if (!cfg.enabled || cfg.accounts.isEmpty() || queue.size() == 0) return
        scope.launch(Dispatchers.IO) {
            flushMutex.withLock {
                val pending = queue.snapshot()
                if (pending.isEmpty()) return@withLock
                val sent = ArrayList<QueuedScrobble>()
                var lastErr: String? = null
                var lastTitle: String? = null
                cfg.accounts.forEach { account ->
                    val forService = pending.filter { it.service == account.service }
                    if (forService.isEmpty()) return@forEach
                    client.scrobbleBatch(account, forService)
                        .onSuccess {
                            sent += forService
                            lastTitle = forService.lastOrNull()?.let { "${it.title} · ${it.artist}" }
                        }
                        .onFailure { err ->
                            lastErr = err.message ?: "Scrobble failed"
                        }
                }
                queue.removeAll(sent)
                _status.value = _status.value.copy(
                    queuedCount = queue.size(),
                    lastScrobbled = lastTitle ?: _status.value.lastScrobbled,
                    lastError = if (sent.isNotEmpty()) null else lastErr,
                )
            }
        }
    }

    private fun saveAccount(account: ScrobbleAccount) {
        updateConfig { cfg ->
            val rest = cfg.accounts.filterNot { it.service == account.service }
            cfg.copy(enabled = true, accounts = rest + account)
        }
    }

    private fun updateConfig(transform: (ScrobbleConfig) -> ScrobbleConfig) {
        val next = transform(_config.value)
        _config.value = next
        val encoded = json.encodeToString(next)
        scope.launch(ioSerial) {
            runCatching {
                configFile.parentFile?.mkdirs()
                val tmp = File(configFile.parentFile, "${configFile.name}.tmp")
                tmp.writeText(encoded)
                tmp.renameTo(configFile)
            }
        }
    }

    private fun loadConfig(): ScrobbleConfig {
        if (!configFile.exists()) return ScrobbleConfig()
        return runCatching { json.decodeFromString<ScrobbleConfig>(configFile.readText()) }
            .getOrElse { ScrobbleConfig() }
    }
}
