package io.github.lizhongpin167.nightwave.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Only provider-local per-login aliases are used, never display names or bearer credentials.
internal fun portraitKey(owner: String): String? {
    if (!Regex("(qqmusic|spotify):[a-zA-Z0-9_-]{1,128}").matches(owner) ||
        owner.endsWith(":guest") || owner.endsWith(":null")) return null
    return digest(owner)
}

private fun digest(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

// A bounded private thumbnail, not a pointer into the evictable HTTP cache.
// The file contains only a URL digest, the refresh time and a downsampled portrait.
internal object AccountPhotos {
    private const val THUMBNAIL_EDGE = 192
    private val locks = Array(8) { Mutex() }
    private val removed = mutableSetOf<String>()
    private fun photo(context: Context, key: String) =
        AtomicFile(File(context.noBackupFilesDir, "profile-$key.bin"))

    fun warm(context: Context, owner: String, avatar: String?) {
        if (avatar.isNullOrBlank() || owner.isBlank()) return
        val app = context.applicationContext as? io.github.lizhongpin167.nightwave.NightWaveApp ?: return
        app.scope.launch {
            try { load(app, owner, avatar) {} }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* An unavailable avatar must not break sign-in. */ }
        }
    }

    @Synchronized fun clear(context: Context, owner: String) {
        val key = portraitKey(owner) ?: return
        removed.add(key)
        runCatching { photo(context, key).delete() }
    }

    suspend fun load(context: Context, owner: String, avatar: String?, emit: (Bitmap) -> Unit) =
        withContext(Dispatchers.IO) {
            val key = portraitKey(owner) ?: return@withContext
            val url = avatar?.toHttpUrlOrNull()?.takeIf {
                it.username.isEmpty() && it.password.isEmpty() && it.port == (if (it.isHttps) 443 else 80)
            }?.newBuilder()?.scheme("https")?.port(443)?.build()?.toString()
            // Keep old photos available offline, but refresh stretched square thumbnails on the next successful load.
            val stamp = url?.let { digest("fit-v2:$it") }
            locks[key.first().code % locks.size].withLock {
                if (synchronized(this@AccountPhotos) { key in removed }) return@withLock
                val file = photo(context, key)
                val old = runCatching {
                    DataInputStream(file.openRead()).use { input ->
                        val hash = input.readUTF()
                        val time = input.readLong()
                        val decoded = BitmapFactory.decodeStream(input) ?: return@use null
                        Triple(hash, time, decoded)
                    }
                }.getOrNull()
                if (old != null) {
                    ensureActive()
                    emit(old.third)
                    if (old.first == stamp && System.currentTimeMillis() - old.second in 0L until 86_400_000L)
                        return@withLock
                }
                if (url == null || stamp == null) return@withLock
                val request = ImageRequest.Builder(context).data(url).size(THUMBNAIL_EDGE).scale(Scale.FIT)
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                    .allowHardware(false).build()
                val result = context.imageLoader.execute(request) as? SuccessResult ?: return@withLock
                // Crop only when drawing the portrait. Forcing a square bitmap here distorts non-square photos.
                val drawable = result.drawable
                val width = drawable.intrinsicWidth
                val height = drawable.intrinsicHeight
                if (width <= 0 || height <= 0) return@withLock
                val scale = minOf(1f, THUMBNAIL_EDGE.toFloat() / maxOf(width, height))
                val bitmap = drawable.toBitmap(
                    (width * scale).roundToInt().coerceAtLeast(1),
                    (height * scale).roundToInt().coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                ensureActive()
                synchronized(this@AccountPhotos) {
                    if (key in removed) return@withLock
                    emit(bitmap)
                    val stream = file.startWrite()
                    try {
                        val data = DataOutputStream(stream)
                        data.writeUTF(stamp)
                        data.writeLong(System.currentTimeMillis())
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, data))
                        data.flush()
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                }
            }
        }
}
