/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A Chromium cookie store on Windows.
 *
 * Chrome and its relatives protect cookie values with AES-256-GCM under one key per profile: the
 * key lives in the profile's `Local State` (`os_crypt.encrypted_key`), itself sealed with DPAPI for
 * the signed-in Windows user. That is why the key is read with [Crypt32Util] rather than a
 * keyring, and why nothing here works for another user's profile.
 *
 * Chrome 127 added App-Bound Encryption (`v20` values): the key is sealed to the browser's own
 * process and cannot be recovered without elevating a copy of the browser's code. Those values are
 * reported as undecryptable instead of being guessed at; the sign-in then says so, and the person
 * can paste the cookie or use Firefox.
 */
internal object WindowsCookies {

    private val json = Json { ignoreUnknownKeys = true }

    /** `os_crypt.encrypted_key` from [localState], unsealed by DPAPI; null when there is none. */
    fun key(localState: Path): ByteArray? = runCatching {
        if (!Files.isRegularFile(localState)) return@runCatching null
        val text = Files.readString(localState)
        val encoded = json.parseToJsonElement(text).jsonObject["os_crypt"]
            ?.jsonObject?.get("encrypted_key")
            ?.jsonPrimitive?.content
            ?: return@runCatching null
        val raw = Base64.getDecoder().decode(encoded)
        // The blob starts with the ASCII marker "DPAPI": the rest is the sealed key.
        if (raw.size <= 5 || String(raw, 0, 5, StandardCharsets.US_ASCII) != "DPAPI") return@runCatching null
        if (!Windows.isWindows) return@runCatching null
        Crypt32Util.cryptUnprotectData(raw.copyOfRange(5, raw.size))
    }.getOrNull()

    /**
     * A cookie's value: `v10`/`v11` followed by a 12-byte nonce, the ciphertext and a 16-byte tag.
     * Null when this profile's encryption is not one Valen can open.
     */
    fun decrypt(encrypted: ByteArray, key: ByteArray, hostKey: String): String? {
        if (encrypted.size < 3 + 12 + 16) return null
        val prefix = String(encrypted, 0, 3, StandardCharsets.US_ASCII)
        // `v20` is App-Bound Encryption: a different key, held by the browser process alone.
        if (prefix != "v10" && prefix != "v11") return null
        return runCatching {
            val nonce = encrypted.copyOfRange(3, 15)
            val body = encrypted.copyOfRange(15, encrypted.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val plain = cipher.doFinal(body)
            // Newer builds write the cookie's domain hash before the value, as on Linux: drop it
            // only when it really is that hash, never on a guess about the bytes.
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(hostKey.toByteArray(StandardCharsets.UTF_8))
            val payload = if (plain.size > 32 && plain.copyOfRange(0, 32).contentEquals(digest)) {
                plain.copyOfRange(32, plain.size)
            } else {
                plain
            }
            val text = String(payload, StandardCharsets.UTF_8)
            if (text.any { it.code < 0x20 && it != '\t' }) null else text
        }.getOrNull()
    }
}