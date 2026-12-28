package io.github.lizhongpin167.nightwave.data

import android.content.Context
import android.os.SystemClock
import androidx.work.*
import io.github.lizhongpin167.nightwave.NightWaveApp
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

/** Fill missing metadata without blocking directory listing or the library UI. */
class MetadataWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repo = (applicationContext as NightWaveApp).repository
        val source = repo.dao.source(inputData.getString("source").orEmpty()) ?: return@withContext Result.success()
        val failedOnly = inputData.getBoolean("failedOnly", false)
        val refreshMissing = inputData.getBoolean("refreshMissing", false) && runAttemptCount == 0
        val indexed = repo.dao.sourceTracks(source.id)
        val pending = indexed.filter {
            if (failedOnly) it.indexFailure == MetadataCache.revision(it)
            else MetadataCache.needsRead(it) || it.indexFailure.isNotBlank() || (refreshMissing && !MetadataCache.complete(it))
        }.sortedWith(compareByDescending<Track> { it.recent }.thenByDescending { it.favorite })
        val queue = pending.associateByTo(LinkedHashMap(), Track::id)
        val started = SystemClock.elapsedRealtime()
        fun readState(track: Track) = when {
            track.indexFailure.isNotBlank() -> ReadState.FAILED
            MetadataCache.needsRead(track) -> ReadState.PENDING
            !MetadataCache.complete(track) || track.cover.isBlank() -> ReadState.MISSING_TAGS
            else -> ReadState.COMPLETE
        }
        val states = indexed.associate { it.id to readState(it) }.toMutableMap()
        suspend fun publish(phase: String) {
            val failed = states.values.count { it == ReadState.FAILED }
            val missing = states.values.count { it == ReadState.MISSING_TAGS }
            val read = missing + states.values.count { it == ReadState.COMPLETE }
            val stats = "已发现 ${indexed.size} 首 · 已读取 $read 首 · 失败 $failed 首"
            val incomplete = if (missing > 0) " · $missing 首缺标签或封面" else ""
            repo.dao.setIndexProgress(source.id, "$phase\n$stats$incomplete",
                source.metadataMs + SystemClock.elapsedRealtime() - started, failed)
        }
        var failures = 0
        publish(if (pending.isEmpty()) "读取完成" else "正在读取曲目信息")
        if (source.sonic && pending.isNotEmpty()) {
            try {
                repo.remote.sonic.ping(source)
            } catch (_: java.io.IOException) {
                currentCoroutineContext().ensureActive()
                publish("服务器暂不可用，请检查连接后重新扫描")
                return@withContext if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
        }
        var index = 0
        while (queue.isNotEmpty()) {
            ensureActive()
            if (SystemClock.elapsedRealtime() - started >= TimeUnit.MINUTES.toMillis(8)) {
                publish("等待继续读取")
                return@withContext Result.retry()
            }
            val batch = repo.visibleMetadataIds.asSequence().mapNotNull(queue::get).take(4).toMutableList()
            batch.forEach { queue.remove(it.id) }
            val next = queue.values.iterator()
            while (batch.size < 4 && next.hasNext()) {
                batch.add(next.next())
                next.remove()
            }
            val outcomes = batch.map { track -> async {
                val reason = try {
                    val result = repo.enrich(track.id, strict = true, refreshMissing = refreshMissing || track.indexFailure.isNotBlank())
                    if (result != null && MetadataCache.needsRead(result)) "资料未能保存或封面未能缓存" else ""
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.w("NightWaveIndex", "Metadata read failed (${source.kind}, ${error.javaClass.simpleName})")
                    when (error) {
                        is java.net.SocketTimeoutException -> "来源连接或读取超时"
                        is java.net.ConnectException, is java.net.UnknownHostException -> "无法连接音乐来源"
                        is java.io.IOException -> "文件读取失败，请检查来源和读取权限"
                        else -> "无法解析此文件的曲目信息"
                    }
                }
                repo.dao.setIndexFailure(track.id, track.scan,
                    if (reason.isNotEmpty()) MetadataCache.revision(track) else "", reason)
                repo.dao.track(track.id) to reason.isNotEmpty()
            } }.awaitAll()
            for ((track, failed) in outcomes) {
                if (track != null) states[track.id] = readState(track)
                if (failed) failures++
            }
            if (index++ % 2 == 0) publish("正在读取曲目信息")
        }
        val retry = failures > 0 && runAttemptCount < 3
        publish(if (retry) "等待重试" else if (failures > 0) "读取结束，有失败曲目" else "读取完成")
        if (retry) Result.retry() else Result.success()
    }

    private enum class ReadState { PENDING, FAILED, MISSING_TAGS, COMPLETE }

    companion object {
        fun enqueue(context: Context, source: Source, refresh: Boolean = false, failedOnly: Boolean = false, recheckMissing: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<MetadataWorker>()
                .setInputData(workDataOf("source" to source.id, "refreshMissing" to recheckMissing, "failedOnly" to failedOnly))
                // Android may mark a reachable LAN as unvalidated when the WAN is offline.
                .apply {
                    if (!source.sonic) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                }
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "metadata-${source.id}", if (refresh || failedOnly) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request
            )
        }
    }
}
