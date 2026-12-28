package io.github.lizhongpin167.nightwave.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.*
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Download
import kotlinx.coroutines.*
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel("downloads", io.github.lizhongpin167.nightwave.ui.androidLabel(applicationContext,"离线下载"), NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, "downloads").setSmallIcon(R.drawable.ic_nightwave)
            .setContentTitle(io.github.lizhongpin167.nightwave.ui.androidLabel(applicationContext,"夜航正在下载音乐")).setContentText(io.github.lizhongpin167.nightwave.ui.androidLabel(applicationContext,"可在下载页面暂停或取消")).setOngoing(true).build()
        return if (android.os.Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id.hashCode(), notification)
    }
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as NightWaveApp
        val id = inputData.getString("trackId") ?: return@withContext Result.failure()
        val dao = app.repository.dao
        val track = dao.track(id) ?: return@withContext Result.failure()
        val source = dao.source(track.sourceId) ?: return@withContext Result.failure()
        val lock = app.downloadLocks.getOrPut(id) { kotlinx.coroutines.sync.Mutex() }
        lock.lock()
        val folder = File(applicationContext.filesDir, "downloads").apply { mkdirs() }
        val partial = File(folder, "$id.part")
        val identity = File(folder, "$id.identity")
        try {
            if (dao.track(id)?.sourceId != source.id || dao.source(source.id) == null) return@withContext Result.failure()
            setForeground(getForegroundInfo())
            var signature = "${track.path}|${track.size}|${track.modified}"
            var canResume = track.modified > 0
            if(source.kind in setOf("NIGHTWAVE", "WEBDAV")) {
                app.remote.http.request(source,track.path,"HEAD").use { response ->
                    val tag=response.header("ETag").orEmpty();val modified=response.header("Last-Modified").orEmpty()
                    signature += "|$tag|$modified|${response.header("Content-Length")}"
                    canResume=tag.isNotBlank()||modified.isNotBlank()
                }
            }
            if(partial.exists() && (!canResume || !identity.exists() || identity.readText() != signature)) partial.delete()
            identity.writeText(signature)
            app.remote.reader(source, track.path, track.size).use { reader ->
                val total = reader.length
                var position = partial.length()
                if(total > 0 && position > total) { partial.delete(); position = 0 }
                dao.saveDownload(Download(id, "running", position, total.coerceAtLeast(0)))
                RandomAccessFile(partial, "rw").use { output ->
                    output.seek(position)
                    val buffer = ByteArray(64 * 1024)
                    var last = 0L
                    while(true) {
                        ensureActive()
                        val n = reader.readAt(position, buffer, 0, buffer.size)
                        if(n < 0) break
                        if(n == 0) continue
                        output.write(buffer, 0, n); position += n
                        if(System.currentTimeMillis() - last > 500) {
                            dao.saveDownload(Download(id, "running", position, reader.length.coerceAtLeast(0))); last = System.currentTimeMillis()
                        }
                    }
                    output.fd.sync()
                    if(reader.length > 0 && position != reader.length) throw java.io.IOException("文件尚未下载完整")
                }
                ensureActive()
                if(track.lyrics.isBlank() || track.cover.isBlank()) {
                    try { app.repository.enrich(id,refreshMissing=true) }
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){ /* Embedded tags can already be present in the audio. */ }
                }
                ensureActive()
                withContext(NonCancellable) {
                    val latest=dao.track(id) ?: throw java.io.IOException("歌曲已移除")
                    val path=io.github.lizhongpin167.nightwave.data.MusicFiles.publish(app,latest,partial)
                    dao.saveTrack(latest.copy(downloadPath=path))
                    dao.saveDownload(Download(id,"complete",position,position))
                    identity.delete()
                    partial.delete()
                }
            }
            Result.success()
        } catch(error: CancellationException) {
            withContext(NonCancellable) { dao.saveDownload(Download(id, "paused", partial.length(), track.size.coerceAtLeast(0))) }
            throw error
        } catch(e:io.github.lizhongpin167.nightwave.data.AudioTags.Unwritable) {
            dao.saveDownload(Download(id,"failed",partial.length(),track.size.coerceAtLeast(0),e.message.orEmpty()))
            Result.failure()
        } catch(_: Exception) {
            dao.saveDownload(Download(id, "failed", partial.length(), track.size.coerceAtLeast(0), "下载失败，请检查连接后重试"))
            Result.failure()
        } finally {
            lock.unlock()
        }
    }
    companion object {
        fun enqueue(context: Context, id: String, wifiOnly: Boolean) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>().setInputData(workDataOf("trackId" to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if(wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("download-$id", ExistingWorkPolicy.KEEP, request)
        }
        fun pause(context: Context, id: String) { WorkManager.getInstance(context).cancelUniqueWork("download-$id") }
    }
}
