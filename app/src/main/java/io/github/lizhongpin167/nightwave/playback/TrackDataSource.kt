package io.github.lizhongpin167.nightwave.playback

import androidx.core.net.toUri
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.CacheDataSource
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.MetadataCache
import io.github.lizhongpin167.nightwave.data.RandomReader
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.sonic
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.QqNetwork
import io.github.lizhongpin167.nightwave.provider.qq.QqQualityMatch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

// Local files, downloads and transcoded streams never need a cache settings read.
internal inline fun cachePlayback(kind: String, downloaded: Boolean, transcodeBitrate: Int, limitMb: () -> Int): Boolean =
    kind != "LOCAL" && !downloaded && transcodeBitrate == 0 && limitMb() > 0

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TrackDataSource(private val app: NightWaveApp) : DataSource {
    private val listeners = mutableSetOf<TransferListener>()
    private var delegate: DataSource? = null
    private var qqResume: Pair<String, QqQualityMatch>? = null

    override fun addTransferListener(transferListener: TransferListener) {
        if (listeners.add(transferListener)) delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val id = dataSpec.uri.lastPathSegment ?: throw IOException("曲目不存在")
        val (track, source) = runBlocking {
            val track = app.repository.dao.track(id) ?: throw IOException("曲目已移除")
            val source = app.repository.dao.source(track.sourceId)
            track to source
        }
        if (track.sourceId.startsWith("qqmusic:")) {
            // No persistent media URL, file cache, or fallback to other providers.
            val previous = qqResume?.takeIf { it.first == track.id && dataSpec.position > 0 }?.second
            val requested = previous?.resumeTier ?: QqNetwork.current(app).read(app)
            val ticket = app.qqMusic.quality.start(track.id)
            val playback = runBlocking { app.qqMusic.playable(track, requested) }
            if (previous?.compatibleWith(playback.actualQuality) == false) {
                throw IOException("QQ Music: incompatible audio range")
            }
            val stream = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
                com.lladlam.melox.core.network.MeloXHttpClient.shared
            ).createDataSource()
            delegate = stream
            listeners.forEach(stream::addTransferListener)
            val size = stream.open(dataSpec.buildUpon().setUri(playback.url)
                .setHttpRequestHeaders(playback.requestHeaders).build())
            if (!app.qqMusic.owns(track.sourceId)) throw IOException("QQ Music: account changed")
            val match = QqQualityMatch(previous?.requested ?: requested, playback.actualQuality)
            qqResume = track.id to match
            app.qqMusic.quality.opened(ticket, match)
            return size
        }
        if (track.sourceId.startsWith("js:")) {
            try {
                val plugin = app.cloud.enabled(track.sourceId) ?: throw IOException("插件已停用")
                val url = runBlocking { app.cloud.provider(plugin).resolve(track, app.cloud.quality()) }
                val client = io.github.lizhongpin167.nightwave.cloud.CloudHttp.client(plugin.hosts)
                val stream = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).createDataSource()
                delegate = stream
                listeners.forEach(stream::addTransferListener)
                return stream.open(dataSpec.buildUpon().setUri(url).build())
            } catch (e: Exception) { throw IOException("在线音源不可用",e) }
        }
        if(track.downloadPath.startsWith("content://") &&
            io.github.lizhongpin167.nightwave.data.MusicFiles.readable(app,track.downloadPath)) {
            val local=ContentDataSource(app)
            delegate=local
            listeners.forEach(local::addTransferListener)
            return local.open(dataSpec.buildUpon().setUri(track.downloadPath.toUri()).build())
        }
        val offline = track.downloadPath.takeIf(String::isNotBlank)?.let(::File)?.takeIf(File::isFile)
        val playbackSource = source ?: if (offline != null) Source(track.sourceId, "离线音乐", "LOCAL")
            else throw IOException("音乐来源已移除")
        // Never mix transcoded offsets or sizes with the original-file cache.
        val limit = if (offline == null && playbackSource.sonic) app.cloud.serverBitrate() else 0
        val upstream = DataSource.Factory { TrackReaderDataSource(app, track, playbackSource, offline, limit) }
        val cache = runCatching {
            val enabled = cachePlayback(playbackSource.kind, offline != null, limit) {
                runBlocking { app.preferences.appearance.first().audioCacheMb }
            }
            if (enabled) app.audioCache else null
        }.getOrNull()
        val opened = if (cache != null) CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource() else upstream.createDataSource()
        delegate = opened
        listeners.forEach(opened::addTransferListener)
        val request = if (cache != null) dataSpec.buildUpon().setKey(MetadataCache.key(track)).build() else dataSpec
        return opened.open(request)
    }

    override fun getUri() = delegate?.uri
    override fun read(buffer: ByteArray, offset: Int, length: Int) =
        delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
    override fun close() {
        val current = delegate
        delegate = null
        current?.close()
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class TrackReaderDataSource(
    private val app: NightWaveApp,
    private val track: Track,
    private val source: Source,
    private val offline: File?,
    private val limit:Int
) : BaseDataSource(offline == null && source.kind != "LOCAL") {
    private var reader: RandomReader? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = C.LENGTH_UNSET.toLong()
    override fun getUri() = uri
    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val opened = if(offline != null) {
            val file = RandomAccessFile(offline, "r")
            object : RandomReader {
                override val length = file.length()
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int { file.seek(position); return file.read(buffer, offset, count) }
                override fun close() { file.close() }
            }
        } else if (limit>0) {
            app.remote.sonic.reader(source,track.path,-1,limit)
        } else {
            app.remote.reader(source, track.path, track.size)
        }
        reader = opened; position = dataSpec.position
        remaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            opened.length > 0 -> (opened.length - position).coerceAtLeast(0)
            else -> C.LENGTH_UNSET.toLong()
        }
        transferStarted(dataSpec)
        return remaining
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if(length == 0) return 0
        if(remaining == 0L) return C.RESULT_END_OF_INPUT
        val size = if(remaining >= 0) minOf(remaining, length.toLong()).toInt() else length
        val n = reader?.readAt(position, buffer, offset, size) ?: -1
        if(n < 0) return C.RESULT_END_OF_INPUT
        position += n; if(remaining >= 0) remaining -= n
        bytesTransferred(n); return n
    }
    override fun close() {
        val current = reader; reader = null; uri = null
        if(current != null) try { current.close() } finally { transferEnded() }
    }
}
