package io.github.lizhongpin167.nightwave.playback

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Finishes persisted work from releases that warmed audio after indexing. */
@androidx.annotation.Keep // WorkManager looks up the class by the name persisted by older builds.
class AudioWarmupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = Result.success()
}
