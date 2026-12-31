package io.github.lizhongpin167.nightwave.data

import androidx.core.net.toUri
import android.content.ContentUris
import android.content.Context
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import io.github.lizhongpin167.nightwave.lyrics.decodeLyricText
import io.github.lizhongpin167.nightwave.source.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

class LibraryRepository(val context: Context, val dao: LibraryDao, val remote: RemoteAccess, val secrets: Secrets) {
    private val scans = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val syncLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    suspend fun initialize() {
        if(dao.source("local") == null) dao.saveSource(Source("local", "手机音乐", SourceKind.LOCAL.name))
    }
    internal suspend fun saveRemoteSource(input: RemoteSourceInput, existing: Source?): Source {
        val connection = input.connection()
        val sameConnection = existing?.takeIf {
            it.fnNas == (input.nasCode != null) && connection.matches(it, input.kind, input.username)
        }
        var source = (sameConnection ?: Source(UUID.randomUUID().toString(), input.name.trim(), input.kind.name)).copy(
            name = input.name.trim(), endpoint = connection.endpoint, username = input.username.trim(),
            root = connection.root, port = connection.port
        )
        if (input.kind == SourceKind.FNMUSIC) {
            source = source.copy(hostKey = if (input.nasCode == null) input.fnCertificate else "")
        }
        if (input.kind.sonic) {
            val password = input.password ?: sameConnection?.let { secrets.read(it.id).optString("password") }
            require(!password.isNullOrEmpty()) { "请输入密码" }
            remote.sonic.verify(source, password)
            currentCoroutineContext().ensureActive()
        }
        var musicToken = ""
        if (input.kind == SourceKind.FNMUSIC) {
            try {
                if (input.nasCode != null) {
                    val (identity, token) = remote.fnMusic.exchange(source, input.nasCode)
                    source = source.copy(serviceSource = identity)
                    musicToken = token
                } else {
                    musicToken = remote.fnMusic.verify(source, input.password.orEmpty())
                    source = source.copy(serviceSource = "fn-music")
                }
                if (input.keepLogin) source = source.copy(serviceSource = source.serviceSource + ":keep")
            } catch (_: javax.net.ssl.SSLException) {
                throw IllegalArgumentException(when {
                    source.hostKey.isNotEmpty() -> "证书已变化或失效，请重新核对指纹"
                    input.nasCode == null -> "HTTPS 验证失败。自签名服务器可点「查看证书」核对后继续"
                    else -> "HTTPS 验证失败，请核对端口、域名和证书"
                })
            } catch (_: java.net.SocketTimeoutException) {
                throw IllegalArgumentException("连接飞牛超时，请检查地址、端口和网络")
            } catch (_: java.net.SocketException) {
                throw IllegalArgumentException("无法连接飞牛，请检查 IP 和端口")
            } catch (e: IOException) {
                throw IllegalArgumentException(e.message?.takeIf { "飞牛" in it } ?: "未连接到飞牛音乐，请检查服务和端口")
            }
            currentCoroutineContext().ensureActive()
        }
        if (!input.kind.sonic && input.kind != SourceKind.FNMUSIC) {
            if (input.acceptedIdentity.isNotEmpty() && input.kind in setOf(SourceKind.SFTP, SourceKind.FTPS, SourceKind.FTPS_IMPLICIT))
                source = source.copy(hostKey = input.acceptedIdentity)
            val draft = sameConnection?.let { secrets.read(it.id) } ?: JSONObject()
            input.password?.let { draft.put("password", it) }
            input.privateKey?.let { draft.put("privateKey", it) }
            input.passphrase?.let { draft.put("passphrase", it) }
            remote.checkDraft(source, draft)
            currentCoroutineContext().ensureActive()
        }
        val credentialsChanged = input.password != null || input.privateKey != null || input.passphrase != null
        if (musicToken.isNotEmpty()) {
            if (source.fnKeep) secrets.saveMusicToken(source.id, musicToken) else secrets.remove(source.id)
            remote.fnMusic.activate(source, musicToken)
        } else if (sameConnection == null || credentialsChanged) {
            val saved = sameConnection?.let { secrets.read(it.id) }
            secrets.save(source.id,
                input.password ?: saved?.optString("password").orEmpty(),
                input.privateKey ?: saved?.optString("privateKey").orEmpty(),
                input.passphrase ?: saved?.optString("passphrase").orEmpty())
        }
        dao.saveSource(source)
        return source
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun removeSource(source: Source, deleteFiles: Boolean = false) = withContext(Dispatchers.IO) {
        require(source.id != "local")
        val app = context.applicationContext as io.github.lizhongpin167.nightwave.NightWaveApp
        val work = androidx.work.WorkManager.getInstance(context)
        for (name in listOf("metadata-${source.id}", "warm-audio-${source.id}")) {
            work.cancelUniqueWork(name).result.get()
        }
        val tracks = dao.sourceTracks(source.id)
        val pendingDownloads = dao.sourceDownloadIds(source.id).toSet()
        val removed = ArrayList<String>(tracks.size)
        val artFiles = if (deleteFiles) File(context.filesDir, "art").listFiles().orEmpty()
            .groupBy { it.name.substringBefore('-').substringBefore('.') } else emptyMap()
        for (track in tracks) {
            val id = track.id
            if (id in pendingDownloads) work.cancelUniqueWork("download-$id").result.get()
            if (!deleteFiles && id !in pendingDownloads && track.downloadPath.isBlank()) {
                removed.add(id)
                continue
            }
            app.downloadLocks.getOrPut(id) { Mutex() }.withLock {
                metadataLocks.getOrPut(id) { Mutex() }.withLock metadata@{
                    val latest = dao.track(id) ?: return@metadata
                    val downloads = File(context.filesDir, "downloads")
                    val saved = MusicFiles.readable(context,latest.downloadPath)
                    if (deleteFiles) {
                        MusicFiles.remove(context,latest.downloadPath)
                        val audio = File(downloads, "$id.audio")
                        (listOf(audio, File(downloads, "$id.part"), File(downloads, "$id.identity")) +
                            artFiles[id].orEmpty().filter {
                                it.name.startsWith("$id-") || it.name == "$id.cover" || it.name == "$id.cover.part"
                            }).forEach { if (it.isFile && !it.delete()) throw IOException("无法清除本地缓存") }
                        app.audioCache.removeResource(MetadataCache.key(latest))
                    }
                    if (deleteFiles || !saved) {
                        removed.add(id)
                    }
                }
            }
        }
        dao.finishSourceRemoval(source.id, removed)
        remote.fnMusic.forget(source.id)
        secrets.remove(source.id)
    }
    suspend fun browse(source: Source, path: String) = withContext(Dispatchers.IO) { remote.list(source, path) }
    suspend fun scan(source: Source, warn: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        if(scans.putIfAbsent(source.id, true) != null) return@withContext
        val stamp = System.currentTimeMillis()
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            dao.saveSource(source.copy(status = "正在索引", directoryMs = 0, metadataMs = 0, indexFailed = 0))
            if (source.kind != SourceKind.LOCAL.name) {
                androidx.work.WorkManager.getInstance(context)
                    .cancelUniqueWork("metadata-${source.id}").result.get()
            }
            when(SourceKind.valueOf(source.kind)) {
                SourceKind.LOCAL -> if(source.root.isNotBlank()) scanFolder(source, source.root.toUri(), stamp) else scanLocal(source, stamp)
                SourceKind.NIGHTWAVE -> scanService(source, stamp)
                SourceKind.NAVIDROME, SourceKind.SUBSONIC -> {
                    remote.sonic.scan(source, stamp) { dao.mergeRemoteTracks(it) }
                    val lists = try { remote.sonic.playlists(source) } catch (_: IOException) {
                        currentCoroutineContext().ensureActive()
                        warn("曲库已读取，歌单未更新，已保留上次的歌单")
                        null
                    }
                    if (lists != null) dao.replaceSyncedLists(source.id, lists)
                }
                SourceKind.FNMUSIC -> {
                    remote.fnMusic.scan(source, stamp) { batch -> dao.mergeRemoteTracks(batch) }
                    val lists = try { remote.fnMusic.playlists(source) } catch (_: IOException) {
                        currentCoroutineContext().ensureActive()
                        warn("飞牛曲库已读取，歌单未更新，已保留上次的歌单")
                        null
                    }
                    if (lists != null) dao.replaceSyncedLists(source.id, lists)
                }
                else -> scanRemote(source, stamp)
            }
            dao.prune(source.id, stamp)
            val duration = android.os.SystemClock.elapsedRealtime() - started
            dao.source(source.id)?.let { dao.saveSource(it.copy(directoryMs = duration, metadataMs = 0)) }
            if (source.kind == SourceKind.LOCAL.name) {
                dao.setSourceStatus(source.id, "目录已索引")
            } else {
                dao.setSourceStatus(source.id, MetadataCache.sourceStatus(dao.sourceTracks(source.id)))
                MetadataWorker.enqueue(context, source, refresh = true)
            }
        } catch(error: Exception) {
            withContext(NonCancellable) {
                dao.setSourceStatus(source.id, if (error is CancellationException) "已停止扫描" else "扫描未完成")
            }
            throw error
        } finally { scans.remove(source.id) }
    }
    private suspend fun merge(track: Track) {
        dao.mergeLocalTrack(track)
    }
    suspend fun resumeMetadata() {
        dao.allSources().filter {it.kind!="LOCAL"}.forEach { source ->
            val tracks = dao.sourceTracks(source.id)
            val oldStatus = source.status in setOf("扫描完成", "索引与封面已缓存")
            if (source.status.startsWith("正在索引") && !scans.containsKey(source.id)) {
                dao.setSourceStatus(source.id, "目录扫描中断")
            } else if (tracks.isNotEmpty() && oldStatus) {
                dao.setSourceStatus(source.id, MetadataCache.sourceStatus(tracks))
            }
            val reread = oldStatus && tracks.any { !MetadataCache.complete(it) }
            if (reread || tracks.any { MetadataCache.needsRead(it) }) {
                MetadataWorker.enqueue(context, source, refresh = reread, recheckMissing = reread)
            }
        }
    }
    private suspend fun scanLocal(source: Source, stamp: Long) {
        val owned=dao.publishedFiles().mapNotNull { runCatching { DocumentsContract.getDocumentId(it.toUri()).substringAfter(':') }.getOrNull() }.toSet()
        val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DISPLAY_NAME,
            if(android.os.Build.VERSION.SDK_INT>=29) "relative_path" else "_data")
        context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns, "${MediaStore.Audio.Media.IS_MUSIC}!=0 AND is_ringtone=0 AND is_alarm=0 AND is_notification=0"+
            (if(android.os.Build.VERSION.SDK_INT>=31)" AND is_recording=0" else ""), null, null)?.use { cursor ->
            while(cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val filename=cursor.getString(8).orEmpty()
                val fullPath=cursor.getString(9).orEmpty().let { if(android.os.Build.VERSION.SDK_INT>=29) it+filename else it.removePrefix("/storage/emulated/0/") }
                if(MusicFiles.excluded(fullPath) || fullPath in owned) continue
                val path = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)).toString()
                merge(Track(trackId(source.id, path), source.id, path = path, title = cursor.getString(1) ?: "未命名歌曲",
                    artist = cursor.getString(2) ?: "未知歌手", album = cursor.getString(3) ?: "未知专辑", duration = cursor.getLong(4),
                    size = cursor.getLong(5), modified = cursor.getLong(6) * 1000,
                    cover = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), cursor.getLong(7)).toString(), scan = stamp,
                    fileName = cursor.getString(8).orEmpty(), format = cursor.getString(8).orEmpty().substringAfterLast('.', "").uppercase()))
            }
        }
    }
    suspend fun addFolder(uri: Uri) = withContext(Dispatchers.IO) {
        val id = trackId("folder", uri.toString())
        val source = Source(id, "已授权文件夹", SourceKind.LOCAL.name, endpoint = uri.toString(), root = uri.toString())
        dao.saveSource(source); scan(source)
    }
    private suspend fun scanFolder(source: Source, tree: Uri, stamp: Long) {
        val owned=dao.publishedFiles().mapNotNull {runCatching{DocumentsContract.getDocumentId(it.toUri())}.getOrNull()}.toSet()
        val queue = ArrayDeque<String>(); queue.add(DocumentsContract.getTreeDocumentId(tree)); var visited = 0
        while(queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            if(++visited > 10000) throw IOException("目录过多，请选择较小的音乐文件夹")
            val parent = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val rows = mutableListOf<Entry>()
            val sidecars = mutableMapOf<String, Entry>()
            val listing = try {
                context.contentResolver.query(children, columns, null, null, null)
            } catch (_: IllegalArgumentException) {
                // Some providers reject the optional timestamp column altogether.
                context.contentResolver.query(children, columns.take(4).toTypedArray(), null, null, null)
            } ?: throw IOException("无法读取已授权文件夹")
            listing.use { cursor ->
                val size = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modified = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                fun value(index: Int) = if (index < 0 || cursor.isNull(index)) 0L else cursor.getLong(index).coerceAtLeast(0L)
                while(cursor.moveToNext()) {
                    val docId = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    if(docId in owned || MusicFiles.excluded(docId.substringAfter(':')) || MusicFiles.excluded(name)) continue
                    if(cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) queue.add(docId)
                    else if (isAudio(name) || name.endsWith(".lrc", true)) {
                        val path = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
                        // DocumentsContract timestamps are already milliseconds (MediaStore uses seconds).
                        val bytes = value(size)
                        val time = value(modified)
                        val stat = if (tree.authority == MusicFiles.authority && (time == 0L || bytes == 0L))
                            AudioStamp.read(context, path.toUri()) else null
                        val entry = Entry(path, name, false,
                            if (bytes > 0) bytes else stat?.size?.coerceAtLeast(0L) ?: 0L,
                            if (time > 0) time else (stat?.seconds ?: 0L) * 1000L)
                        if (name.endsWith(".lrc", true)) sidecars.putIfAbsent(name.lowercase(), entry)
                        else rows += entry
                    }
                }
            }
            for (audio in rows) {
                currentCoroutineContext().ensureActive()
                val lrc = sidecars[audio.name.substringBeforeLast('.').lowercase() + ".lrc"]
                val text = if (lrc == null) "" else try {
                    context.contentResolver.openInputStream(lrc.path.toUri())?.use {
                        decodeLyricText(it.readBytesLimited(512 * 1024))
                    }.orEmpty()
                } catch (cancel: CancellationException) { throw cancel }
                  catch (_: Exception) { "" }
                merge(MetadataCache.folderTrack(source.id, audio, lrc, text, stamp))
            }
        }
    }
    private suspend fun scanRemote(source: Source, stamp: Long) {
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(source.root.ifBlank { if(source.kind == "WEBDAV") source.endpoint else if(source.kind == "SFTP") "." else if(source.kind in setOf("FTP", "FTPS", "FTPS_IMPLICIT")) "/" else "" } to 0)
        val visited = mutableSetOf<String>()
        val batch = ArrayList<Track>(128)
        var count = 0
        remote.withDirectoryLister(source) { listDirectory ->
            while (queue.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val (path, depth) = queue.removeFirst()
                if (!visited.add(path)) continue
                if (visited.size > 10000 || depth > 64) throw IOException("目录过多或层级过深")
                val children = listDirectory(path)
                children.filter(Entry::directory).forEach { queue.add(it.path to depth + 1) }
                val sidecars = children.filter { !it.directory && it.name.endsWith(".lrc", true) }
                    .associateBy { it.name.lowercase(java.util.Locale.ROOT) }
                for (entry in children) {
                    if (entry.directory || !isAudio(entry.name)) continue
                    currentCoroutineContext().ensureActive()
                    val title = entry.name.substringBeforeLast('.')
                    val sidecar = sidecars[(title + ".lrc").lowercase(java.util.Locale.ROOT)]
                    batch.add(Track(trackId(source.id, entry.path), source.id, path = entry.path, title = title,
                        size = entry.size, modified = entry.modified, scan = stamp,
                        lyricPath = sidecar?.path.orEmpty(),
                        lyricRevision = sidecar?.let { trackId(it.path, "${it.size}:${it.modified}") }.orEmpty(),
                        fileName = entry.name, format = entry.name.substringAfterLast('.', "").uppercase()))
                    count++
                    if (batch.size == 128) {
                        dao.mergeRemoteTracks(batch)
                        batch.clear()
                        dao.setSourceStatus(source.id, "正在索引 · 已发现 $count 首")
                    }
                }
            }
        }
        if (batch.isNotEmpty()) dao.mergeRemoteTracks(batch)
    }
    fun serviceUrl(source: Source, route: String): String = source.endpoint.trimEnd('/') + "/" + route.trimStart('/')
    private fun json(source: Source, path: String): JSONObject = JSONObject(remote.http.bytes(source, serviceUrl(source, path), 32L * 1024 * 1024).toString(Charsets.UTF_8))
    fun post(source: Source, path: String, action: String, payload: JSONObject): JSONObject {
        val url = serviceUrl(source, path)
        val parsed = java.net.URI(source.endpoint)
        val origin = "${parsed.scheme}://${parsed.rawAuthority}"
        remote.http.request(source, url, "POST", payload.toString().toRequestBody("application/json".toMediaType()),
            mapOf("Origin" to origin, "X-Nightwave-Action" to action)).use { response ->
            if(!response.isSuccessful) throw IOException("服务拒绝更新（HTTP ${response.code}）")
            return JSONObject(response.body!!.string())
        }
    }
    suspend fun serverSources(source: Source): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val version = json(source, "api/version")
        require(version.optInt("protocolVersion") == 2) { "夜航接口版本不兼容" }
        val rows = json(source, "api/sources").optJSONArray("sources") ?: JSONArray()
        (0 until rows.length()).map { rows.getJSONObject(it).let { row -> row.getString("id") to row.optString("name", "曲库") } }
    }
    private suspend fun scanService(source: Source, stamp: Long) {
        val version = json(source, "api/version")
        require(version.optInt("protocolVersion") == 2) { "夜航接口版本不兼容" }
        val payload = json(source, "api/library?source=${Uri.encode(source.serviceSource)}")
        val rows = payload.getJSONArray("tracks")
        val batch = ArrayList<Track>(128)
        for(index in 0 until rows.length()) {
            currentCoroutineContext().ensureActive()
            val row = rows.getJSONObject(index); val remoteId = row.getString("id")
            val cues = row.optJSONArray("lyrics")
            val lyrics = if(cues != null && cues.length() > 0) (0 until cues.length()).joinToString("\n") {
                val cue = cues.getJSONObject(it); val time = (cue.optDouble("time") * 1000).toLong()
                "[%02d:%02d.%03d]%s".format(time / 60000, time / 1000 % 60, time % 1000, cue.optString("text"))
            } else row.optString("plainLyrics")
            fun url(key: String): String {
                val raw = row.optString(key)
                return if(raw.isBlank()) "" else java.net.URI(source.endpoint + "/").resolve(raw).toString()
            }
            batch.add(Track(trackId(source.id, remoteId), source.id, remoteId, url("audioUrl"), row.optString("title", "未命名歌曲"),
                row.optString("artist", "未知歌手"), row.optString("album", "未知专辑"), (row.optDouble("duration", 0.0) * 1000).toLong(),
                url("coverUrl"), lyrics, scan = stamp, size=row.optLong("size"),modified=row.optLong("modified"),fileName = row.optString("fileName"), format = row.optString("format").uppercase(),albumArtist=row.optString("albumArtist")))
            if (batch.size == 128) {
                dao.mergeRemoteTracks(batch)
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) dao.mergeRemoteTracks(batch)
        sync(source)
    }
    suspend fun favorite(track: Track) {
        dao.saveTrack(track.copy(favorite = !track.favorite))
        val source = dao.source(track.sourceId) ?: return
        if(source.kind == "NIGHTWAVE") {
            val op = JSONObject().put("kind", "favorite").put("id", track.remoteId).put("value", !track.favorite)
            dao.enqueue(Pending(sourceId = source.id, payload = JSONObject().put("type", "profile").put("operation", op).toString()))
        }
    }
    suspend fun recordRecent(track: Track) {
        dao.recordRecent(track.id, System.currentTimeMillis())
        val source = dao.source(track.sourceId) ?: return
        if(source.kind == "NIGHTWAVE") {
            val op = JSONObject().put("kind", "recent").put("id", track.remoteId)
            dao.enqueue(Pending(sourceId = source.id, payload = JSONObject().put("type", "profile").put("operation", op).toString()))
        }
    }
    suspend fun sync(source: Source) = withContext(Dispatchers.IO) {
        if(source.kind != "NIGHTWAVE") return@withContext
        syncLocks.getOrPut(source.id) { Mutex() }.withLock {
        for(pending in dao.pending(source.id)) {
            val data = JSONObject(pending.payload)
            if(data.getString("type") == "profile") {
                val saved = data.optJSONArray("operations") ?: JSONArray().put(data.getJSONObject("operation"))
                val operations = JSONArray()
                for (i in 0 until saved.length()) {
                    val operation = saved.getJSONObject(i)
                    if (operation.optString("kind") != "position") operations.put(operation)
                }
                if (operations.length() > 0) post(source, "api/profile", "profile", JSONObject().put("operations", operations))
            } else {
                val current = json(source, "api/playlists")
                val request = data.getJSONObject("request").put("revision", current.getLong("revision"))
                val result = post(source, "api/playlists?source=${Uri.encode(source.serviceSource)}", "playlists", request)
                if(request.optString("action") == "create") {
                    dao.playlist(data.optString("localId"))?.let { dao.savePlaylist(it.copy(remoteId = result.optString("createdId"))) }
                }
            }
            dao.acknowledge(pending.id)
        }
        val profile = json(source, "api/profile"); val favorites = profile.optJSONObject("favorites"); val recent = profile.optJSONObject("recent")
        for(track in dao.sourceTracks(source.id)) dao.saveTrack(track.copy(
            favorite = favorites?.optJSONObject(track.remoteId)?.optBoolean("value") ?: track.favorite,
            recent = ((recent?.optDouble(track.remoteId, track.recent / 1000.0) ?: 0.0) * 1000).toLong()))
        val lists = json(source, "api/playlists").getJSONArray("playlists")
        val existing = dao.sourcePlaylists(source.id)
        val remoteIds = (0 until lists.length()).map { lists.getJSONObject(it).getString("id") }.toSet()
        existing.filter { it.remoteId.isNotBlank() && it.remoteId !in remoteIds }.forEach { dao.deletePlaylist(it.id) }
        for(i in 0 until lists.length()) {
            val row = lists.getJSONObject(i); val id = row.getString("id"); val ids = row.getJSONArray("trackIds")
            dao.savePlaylist(Playlist(existing.firstOrNull { it.remoteId == id }?.id ?: trackId(source.id, id), source.id, row.getString("name"), JSONArray((0 until ids.length()).map { trackId(source.id, ids.getString(it)) }).toString(), id))
        }
        }
    }
    suspend fun createPlaylist(sourceId: String, name: String) {
        require(name.trim().isNotEmpty()) { "请输入歌单名称" }
        val list = Playlist(UUID.randomUUID().toString(), sourceId, name.trim())
        dao.savePlaylist(list)
        val source = dao.source(sourceId) ?: return
        if(source.kind == "NIGHTWAVE") dao.enqueue(Pending(sourceId = sourceId, payload = JSONObject().put("type", "playlist").put("localId", list.id)
            .put("request", JSONObject().put("action", "create").put("name", list.name)).toString()))
    }
    suspend fun playlistTrack(list: Playlist, track: Track, add: Boolean) {
        require(!list.syncedList) { "服务器同步歌单为只读" }
        require(list.sourceId == track.sourceId) { "歌单只接收同一来源的歌曲" }
        val source = dao.source(list.sourceId) ?: return
        if(source.kind == "NIGHTWAVE") require(list.remoteId.isNotBlank()) { "请先同步新歌单，再添加歌曲" }
        val ids = JSONArray(list.trackIds).let { array -> (0 until array.length()).map { array.getString(it) }.toMutableSet() }
        if(add) ids.add(track.id) else ids.remove(track.id)
        dao.savePlaylist(list.copy(trackIds = JSONArray(ids.toList()).toString()))
        if(source.kind == "NIGHTWAVE") {
            dao.enqueue(Pending(sourceId = source.id, payload = JSONObject().put("type", "playlist").put("request",
                JSONObject().put("action", if(add) "add" else "remove").put("id", list.remoteId).put("trackId", track.remoteId)).toString()))
        }
    }
    suspend fun editPlaylist(list: Playlist, name: String? = null, delete: Boolean = false) {
        require(!list.syncedList) { "服务器同步歌单为只读" }
        val source = dao.source(list.sourceId) ?: return
        if(source.kind == "NIGHTWAVE") {
            require(list.remoteId.isNotBlank()) { "请先同步歌单" }
            val request = JSONObject().put("action", if(delete) "delete" else "rename").put("id", list.remoteId)
            if(!delete) { require(!name.isNullOrBlank()); request.put("name", name!!.trim()) }
            dao.enqueue(Pending(sourceId = source.id, payload = JSONObject().put("type", "playlist").put("request", request).toString()))
        }
        if(delete) dao.deletePlaylist(list.id) else { require(!name.isNullOrBlank()); dao.savePlaylist(list.copy(name = name!!.trim())) }
    }
    @Volatile var visibleMetadataIds: List<String> = emptyList()
    private val metadataLocks=java.util.concurrent.ConcurrentHashMap<String,Mutex>()

    // Refresh the row only after a successful, verified write. Do not clear other
    // metadata, or update the size of the server original for a downloaded copy.
    suspend fun refreshAfterTagWrite(track: Track, tag: String, size: Long): Boolean = withContext(Dispatchers.IO) {
        if (size <= 0 || tag.isBlank()) return@withContext false
        metadataLocks.getOrPut(track.id) { Mutex() }.withLock {
            if (track.downloadPath.isNotBlank()) return@withLock dao.saveVerifiedTag(track, tag, size, track.modified)
            if (!track.path.startsWith("content://") || dao.source(track.sourceId)?.kind != SourceKind.LOCAL.name)
                return@withLock false
            val uri = track.path.toUri()
            val resolver = context.contentResolver
            val stat = AudioStamp.read(context, uri) ?: return@withLock false
            if (stat.size != size) return@withLock false
            val stamp = if (uri.authority == MediaStore.AUTHORITY) null else try {
                resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) it.getLong(0).takeIf { ms -> ms > 0 } else null
                }
            } catch (cancel: CancellationException) { throw cancel }
              catch (_: Exception) { null }
            // MediaStore can lag a closed FD; use its backing file's timestamp.
            dao.saveVerifiedTag(track, tag, size, stamp ?: (stat.seconds * 1000L))
        }
    }
    private fun cacheCover(track: Track, data: ByteArray): String =
        File(context.filesDir, "art/${track.id}-${trackId("art", java.util.Base64.getEncoder().encodeToString(data)).take(12)}.cover")
            .apply { parentFile!!.mkdirs(); writeBytes(data) }.absolutePath

    suspend fun enrich(id: String, strict: Boolean = false, refreshMissing: Boolean = false): Track? =
        metadataLocks.getOrPut(id) { Mutex() }.withLock { readMetadata(id, strict, refreshMissing) }

    private suspend fun readMetadata(id: String, strict: Boolean, refreshMissing: Boolean): Track? = withContext(Dispatchers.IO) {
        val original = dao.track(id) ?: return@withContext null
        var track = original
        val source = dao.source(track.sourceId) ?: return@withContext track
        if (!MetadataCache.needsRead(track) && !(refreshMissing && (!MetadataCache.complete(track) || track.indexFailure.isNotBlank()))) return@withContext track
        if (source.sonic || source.kind == SourceKind.FNMUSIC.name) {
            if (track.coverOrigin.isNotBlank() && MetadataCache.needsRead(track)) {
                try {
                    val bytes = if (source.sonic) remote.sonic.cover(source, track.coverOrigin) else remote.fnMusic.cover(source, track.coverOrigin)
                    val file = File(context.filesDir, "art/${track.id}.cover").apply { parentFile!!.mkdirs() }
                    val temp = File(file.path + ".part")
                    temp.writeBytes(bytes)
                    if (!temp.renameTo(file)) throw IOException("封面缓存写入失败")
                    track = track.copy(cover = file.absolutePath)
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (e is java.net.SocketException || e is java.net.SocketTimeoutException) throw e
                    track = track.copy(cover = "")
                }
            }
            if (track.cover.isNotBlank() && MetadataCache.complete(track)) {
                return@withContext dao.saveMetadata(original, track.copy(metadataKey = MetadataCache.revision(track)))
            }
            // The stream accepts the track GUID as path. Use the same bounded tag readers
            // as file sources instead of treating the GUID as a cover URL.
        } else if(track.remoteId.isNotBlank()) {
            val coverUrl=track.cover.takeIf {it.startsWith("http")} ?: track.coverOrigin.takeIf {it.startsWith("http")}
            if(coverUrl!=null && (!track.cover.startsWith("/") || !File(track.cover).isFile)) {
                try {
                    val bytes=remote.http.bytes(source,coverUrl,4L*1024*1024)
                    val file=File(context.filesDir,"art/${track.id}.cover").apply {parentFile!!.mkdirs()}
                    val temp=File(file.path+".part");temp.writeBytes(bytes)
                    if(!temp.renameTo(file)) throw IOException("封面缓存写入失败")
                    track=track.copy(cover=file.absolutePath,coverOrigin=coverUrl)
                } catch(error:Exception) {if(error is CancellationException || strict)throw error}
            }
            if(MetadataCache.complete(track)) {
                return@withContext dao.saveMetadata(original, track.copy(metadataKey = MetadataCache.revision(track)))
            }
        }
        try {
            val streamSize = if ((source.sonic || source.kind == "FNMUSIC") && track.size <= 0) -1L else track.size
            val sidecarLyrics = try {
                if (track.lyricPath.isBlank()) "" else remote.reader(source, track.lyricPath, 0)
                    .use { it.readSmall(512 * 1024).toString(Charsets.UTF_8) }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                ""
            }
            if (source.kind != "LOCAL" && (track.format.equals("FLAC", true) || track.path.endsWith(".flac", true))) {
                val job = currentCoroutineContext()
                val flac = remote.reader(source, track.path, streamSize).use { reader ->
                    FlacTags.read(reader) { job.ensureActive() }
                }
                if (flac != null) {
                    val fields = flac.fields
                    fun field(key: String, fallback: String) = fields[key]?.takeIf { it.isNotBlank() } ?: fallback
                    val updated = track.copy(
                        title = field("TITLE", track.title), artist = field("ARTIST", track.artist),
                        album = field("ALBUM", track.album), albumArtist = field("ALBUMARTIST", track.albumArtist),
                        duration = flac.duration.takeIf { it > 0 } ?: track.duration,
                        sampleRate = flac.sampleRate.toLong(), cover = if ((source.sonic || source.kind == "FNMUSIC") && track.cover.isNotBlank()) track.cover
                            else flac.art?.let { cacheCover(track, it) } ?: track.cover,
                        lyrics = if ((source.sonic || source.kind == "FNMUSIC") && track.lyrics.isNotBlank()) track.lyrics
                            else sidecarLyrics.ifBlank { field("LYRICS", field("UNSYNCEDLYRICS", track.lyrics)) },
                        metadataKey = MetadataCache.revision(track)
                    )
                    return@withContext dao.saveMetadata(original, updated)
                }
            }
            remote.reader(source, track.path, streamSize).use { upstream ->
                val reader = if (source.kind == "LOCAL") upstream else MetadataReadBudget(upstream)
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(object : MediaDataSource() {
                        override fun getSize() = reader.length
                        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) = reader.readAt(position, buffer, offset, size)
                        override fun close() {}
                    })
                    val cover = retriever.embeddedPicture?.takeIf { it.size <= 4 * 1024 * 1024 }
                        ?.let { cacheCover(track, it) } ?: track.cover
                    val embedded = sidecarLyrics.ifBlank { track.lyrics }.ifBlank {
                        try { EmbeddedLyrics.read(reader) } catch (error: CancellationException) {
                            throw error
                        } catch (_: IOException) { "" }
                    }
                    val updated = track.copy(metadataKey=MetadataCache.revision(track),albumArtist=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: track.albumArtist, lyrics=embedded, title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: track.title,
                        artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: track.artist,
                        album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: track.album,
                        duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: track.duration, cover = cover,
                        bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: track.bitrate,
                        sampleRate = if(android.os.Build.VERSION.SDK_INT >= 31) retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toLongOrNull() ?: track.sampleRate else track.sampleRate)
                    dao.saveMetadata(original, updated)
                } finally { retriever.release() }
            }
        } catch(error: Exception) { if(error is CancellationException || strict) throw error; track }
    }
}

fun java.io.InputStream.readBytesLimited(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val data = ByteArray(8192)
    while(true) { val n = read(data); if(n < 0) break; if(out.size() + n > max) throw IOException("内容超过大小限制"); out.write(data, 0, n) }
    return out.toByteArray()
}
fun RandomReader.readSmall(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val data = ByteArray(8192); var pos = 0L
    while(true) { val n = readAt(pos, data, 0, data.size); if(n < 0) break; if(out.size() + n > max) throw IOException("内容超过大小限制"); out.write(data, 0, n); pos += n }
    return out.toByteArray()
}

/** Limit probing for containers whose tags are not in the initial header. */
internal class MetadataReadBudget(private val upstream: RandomReader, private var remaining: Int = 4 * 1024 * 1024) : RandomReader {
    override val length get() = upstream.length
    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (length > 0 && position >= length) return -1
        if (remaining <= 0 && count > 0) throw java.io.EOFException("曲目信息读取达到上限")
        val read = upstream.readAt(position, buffer, offset, minOf(count, remaining))
        if (read > 0) remaining -= read
        return read
    }
    override fun close() = Unit
}
