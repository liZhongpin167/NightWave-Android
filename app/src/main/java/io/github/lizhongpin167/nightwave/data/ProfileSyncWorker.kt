package io.github.lizhongpin167.nightwave.data

import android.content.Context
import androidx.work.*
import io.github.lizhongpin167.nightwave.NightWaveApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class ProfileSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repo = (applicationContext as NightWaveApp).repository
        var failed = false
        for(source in repo.dao.allSources().filter { it.kind == "NIGHTWAVE" }) {
            try { repo.sync(source) } catch(error: kotlinx.coroutines.CancellationException) { throw error }
            catch(_: Exception) { failed = true }
        }
        if(failed) Result.retry() else Result.success()
    }
    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ProfileSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("nightwave-profile", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
