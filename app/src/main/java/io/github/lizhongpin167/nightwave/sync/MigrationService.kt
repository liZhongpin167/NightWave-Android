package io.github.lizhongpin167.nightwave.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationCompat
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.playback.playbackActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

/** Keeps a user-started import visible. Only the application owns the job and its one-use plan. */
internal class MigrationService : Service() {
    private val scope = MainScope()
    private var observer: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var renewAt = 0L
    private fun activeTransfer(active: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (active && now < renewAt && wake?.isHeld == true) return
        try {
            if (!active) {
                if (wake?.isHeld == true) wake?.release()
                renewAt = 0
                return
            }
            val lock = wake ?: (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NightWave:LikesTransfer")
                .apply { setReferenceCounted(false) }.also { wake = it }
            // Only extend on actual progress. Never keep a stalled request awake indefinitely.
            lock.acquire(120_000L)
            renewAt = now + 60_000L
        } catch (_: SecurityException) { /* Disk recovery still works without a wake lock. */ }
    }
    private val manager by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }
    private val labels by lazy {
        // Before Android 13 the app's language selection is not applied to a Service context.
        val tag = if (Build.VERSION.SDK_INT < 33)
            getSharedPreferences("ui_language", MODE_PRIVATE).getString("tag", "").orEmpty() else ""
        if (tag.isEmpty()) resources else createConfigurationContext(Configuration(resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        }).resources
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        observer?.cancel()
        val builder = try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, labels.getString(R.string.migration15_channel),
                NotificationManager.IMPORTANCE_LOW))
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_nightwave)
                .setContentTitle(labels.getString(R.string.migration_title))
                .setContentIntent(playbackActivity())
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
                .setProgress(0, 0, true)
                .also {
                    val initial = it.build()
                    if (Build.VERSION.SDK_INT >= 29)
                        startForeground(ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                    else startForeground(ID, initial)
                }
        } catch (e: RuntimeException) {
            // The system can reject promotion even after accepting startForegroundService.
            Log.w(TAG, "Foreground import unavailable: " + e.javaClass.simpleName)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        observer = scope.launch {
            val state = (application as NightWaveApp).migrationState
            var phase = 0
            var nextUpdate = 0L
            snapshotFlow { Triple(state.operation, state.processed, state.total) }
                .collectLatest { (operation, processed, total) ->
                    activeTransfer(operation != 0 && operation != R.string.migration16_wait)
                    if (operation == 0) {
                        // A later preview or submit may already have another start queued.
                        if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
                        this@launch.cancel()
                        return@collectLatest
                    }
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        return@collectLatest
                    // Phase changes are immediate. Coalesce rapid counts without losing the latest one.
                    if (phase == operation) delay(nextUpdate - SystemClock.elapsedRealtime())
                    phase = operation
                    nextUpdate = SystemClock.elapsedRealtime() + 1000L
                    val label = labels.getString(operation)
                    val text = if (total > 0) labels.getString(R.string.migration15_progress, label, processed, total)
                        else label
                    try {
                        manager.notify(ID, builder.setContentText(text)
                            .setProgress(total, processed, total <= 0).build())
                    } catch (_: SecurityException) {
                        // Notification permission changed; keep watching for completion.
                    }
                }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        activeTransfer(false)
        observer?.cancel()
        (application as NightWaveApp).migrationState.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        activeTransfer(false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MigrationService"
        private const val CHANNEL = "nightwave.likes.import"
        private const val ID = 15021

        fun begin(app: NightWaveApp) {
            try {
                app.startForegroundService(Intent(app, MigrationService::class.java))
            } catch (e: RuntimeException) {
                // A rejected background start must not cancel the already running in-process job.
                Log.w(TAG, "Foreground start denied: " + e.javaClass.simpleName)
            }
        }
    }
}
