package io.github.lizhongpin167.nightwave.lyrics.ai

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal interface KeyProtection {
    fun seal(site: String, key: String): String
    fun open(site: String, sealedKey: String): String
}

private object AndroidProtection : KeyProtection {
    private const val ALIAS = "nightwave.lyrics.ai.v1"

    private fun masterKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) fail(AiError.KEY)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    // Bind ciphertext to the entire canonical HTTPS endpoint (including port and API path).
    override fun seal(site: String, key: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, masterKey(true))
        cipher.updateAAD(site.toByteArray())
        if (cipher.iv.size != 12) fail(AiError.KEY)
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(key.toByteArray()))
    }

    override fun open(site: String, sealedKey: String): String {
        val data = Base64.getDecoder().decode(sealedKey)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, masterKey(false), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(site.toByteArray())
        return String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
    }
}

private const val CACHE_LIMIT = 2L * 1024 * 1024
private val cacheName = Regex("""[a-f0-9]{64}\.json(?:\.tmp)?""")

private fun File.atomicWrite(text: String, beforeCommit: () -> Unit = {}) {
    val temp = File(parentFile, "$name.tmp")
    try {
        temp.writeText(text)
        beforeCommit()
        Files.move(temp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

private fun String.checkedKey(): String {
    if (length !in 1..4096 || any { it.code !in 33..126 }) fail(AiError.KEY)
    return this
}

private const val MAX_PROFILES = 100
private const val MAX_CONFIG_BYTES = 2L * 1024 * 1024

private class StoredProfile(val info: AiSettings, val sealedKey: String) {
    fun toJson() = JSONObject().put("profileId", info.profileId).put("name", info.name)
        .put("endpoint", info.endpoint).put("model", info.model).put("language", info.language)
        .put("sealed", sealedKey)
}

// The legacy primary profile already uses the entire canonical URL as AAD.
// Additional profiles bind the ID too, even if they share an endpoint.
private fun AiSettings.keySite(): String {
    val url = chatUrl().toString()
    return if (profileId == "primary") url else "profile:$profileId\n$url"
}

internal class AiStore(private val home: File, private val protection: KeyProtection = AndroidProtection) {
    private val config = File(home, "profile.json")
    private var records = emptyMap<String, StoredProfile>()
    private var unreadable = false
    var settings: AiSettings = AiSettings()
        private set
    val savedProfiles: List<AiSettings> get() = records.values.map {
        if (it.info.profileId == settings.profileId) settings else it.info.copy(generation = settings.generation)
    }

    init {
        // Reading v1 requires no key access, write or migration job. The next edit
        // commits all profiles and the global switch together in the v2 file.
        if (config.exists()) try {
            require(config.isFile && config.length() in 1L..MAX_CONFIG_BYTES)
            val root = JSONObject(config.readText())
            val legacy = !root.has("profiles") && !root.has("version")
            val rows = if (legacy) JSONArray().put(root) else {
                require(root.getInt("version") == 2)
                root.getJSONArray("profiles")
            }
            require(rows.length() <= MAX_PROFILES)
            val loaded = linkedMapOf<String, StoredProfile>()
            for (i in 0 until rows.length()) {
                val item = rows.getJSONObject(i)
                val id = if (legacy) "primary" else item.getString("profileId")
                val cipher = item.getString("sealed")
                require(id !in loaded && cipher.length <= 16_384)
                val info = AiSettings(
                    endpoint = item.getString("endpoint").trim(),
                    model = item.getString("model"),
                    language = item.getString("language"),
                    hasKey = cipher.isNotBlank(),
                    profileId = id,
                    name = if (legacy) "" else item.getString("name").trim()
                )
                info.chatUrl()
                loaded[id] = StoredProfile(info, cipher)
            }
            val active = if (legacy) "primary" else root.getString("active")
            val current = loaded[active]?.info ?: AiSettings().also {
                require(loaded.isEmpty() && active.isEmpty())
            }
            // An old "show manual button" preference is not permission to incur charges.
            settings = current.copy(enabled = root.getBoolean("enabled") && current.hasKey &&
                !legacy && root.optInt("autoConsent", 0) == 1)
            records = loaded
        } catch (_: Exception) {
            // Never silently replace a corrupt or newer directory with one blank profile.
            unreadable = true
        }
    }

    private fun commit(next: Map<String, StoredProfile>, active: String, enabled: Boolean) {
        if (unreadable) fail(AiError.STORAGE)
        if (next.size > MAX_PROFILES) fail(AiError.LIMIT)
        val current = next[active]?.info ?: if (next.isEmpty() && active.isEmpty()) AiSettings()
            else fail(AiError.CONFIG)
        val data = JSONObject().put("version", 2).put("enabled", enabled && current.hasKey)
            .put("autoConsent", if (enabled && current.hasKey) 1 else 0)
            .put("active", active).put("profiles", JSONArray().apply {
                next.values.forEach { put(it.toJson()) }
            }).toString()
        if (data.toByteArray().size > MAX_CONFIG_BYTES) fail(AiError.LIMIT)
        home.mkdirs()
        config.atomicWrite(data)
        records = next
        settings = current.copy(enabled = enabled && current.hasKey, generation = settings.generation + 1)
    }

    fun credential(profile: AiSettings, supplied: String): String {
        val url = profile.chatUrl()
        if (supplied.isNotEmpty()) return supplied.checkedKey()
        val prior = records[profile.profileId]?.takeIf { it.info.hasKey } ?: fail(AiError.KEY)
        if (profile.reuseFrom != null) {
            if (profile.reuseFrom != prior.info.endpoint) fail(AiError.KEY)
            // Changing the key without changing the address must still revoke any
            // earlier approval to send that credential to a different service.
            if (profile.generation != settings.generation) fail(AiError.STALE)
        } else if (url != prior.info.chatUrl()) fail(AiError.KEY)
        return try { protection.open(prior.info.keySite(), prior.sealedKey).checkedKey() }
            catch (_: Exception) { fail(AiError.KEY) }
    }

    fun save(profile: AiSettings, supplied: String, forget: Boolean = false) {
        val url = profile.chatUrl()
        val prior = records[profile.profileId]
        if (prior == null && records.size >= MAX_PROFILES) fail(AiError.LIMIT)
        val cipher = when {
            forget -> ""
            supplied.isNotEmpty() -> seal(profile, supplied.checkedKey())
            profile.reuseFrom != null -> seal(profile, credential(profile, ""))
            prior == null || !prior.info.hasKey -> ""
            prior.info.chatUrl() == url -> prior.sealedKey
            else -> ""
        }
        if (profile.enabled && cipher.isBlank()) fail(AiError.KEY)
        val info = profile.copy(enabled = false, endpoint = profile.endpoint.trim(), name = profile.name.trim(),
            hasKey = cipher.isNotBlank(), generation = 0L, reuseFrom = null)
        commit(records + (info.profileId to StoredProfile(info, cipher)), info.profileId, profile.enabled)
    }

    private fun seal(profile: AiSettings, secret: String): String = try {
        protection.seal(profile.keySite(), secret).also { require(it.isNotBlank() && it.length <= 16_384) }
    } catch (_: Exception) { fail(AiError.KEY) }

    fun activate(profileId: String) {
        if (profileId !in records) fail(AiError.CONFIG)
        commit(records, profileId, settings.enabled)
    }

    fun deleteProfile(profileId: String) {
        if (profileId !in records) fail(AiError.CONFIG)
        val next = records - profileId
        val removedActive = profileId == settings.profileId
        val active = if (removedActive) next.keys.firstOrNull().orEmpty() else settings.profileId
        commit(next, active, settings.enabled && !removedActive)
    }

    private fun cachePrefix() = if (settings.profileId == "primary") ""
        else "profile-" + fingerprint(settings.profileId) + "-"

    private fun file(id: String): File {
        val name = "$id.json"
        if (!cacheName.matches(name)) fail(AiError.STORAGE)
        return File(home, cachePrefix() + name)
    }

    fun read(id: String): List<AiAnswer>? {
        val file = file(id)
        if (!file.isFile || file.length() !in 1..CACHE_LIMIT) return null
        return try { decodeAnswers(file.readText()) } catch (_: AiException) { null }
    }

    fun write(id: String, reply: List<AiAnswer>, beforeCommit: () -> Unit = {}) {
        val text = encodeAnswers(reply)
        if (text.toByteArray().size > CACHE_LIMIT) fail(AiError.LIMIT)
        home.mkdirs()
        file(id).atomicWrite(text, beforeCommit)
    }

    fun remove(id: String) {
        val entry = file(id)
        Files.deleteIfExists(entry.toPath())
        Files.deleteIfExists(File(home, entry.name + ".tmp").toPath())
    }

    fun clear() {
        if (!home.exists()) return
        val files = home.listFiles() ?: fail(AiError.STORAGE)
        val prefix = cachePrefix()
        files.filter { it.name.startsWith(prefix) && cacheName.matches(it.name.removePrefix(prefix)) }
            .forEach { Files.deleteIfExists(it.toPath()) }
    }
}
