package io.github.lizhongpin167.nightwave.orbit

import android.app.*
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.*
import io.github.lizhongpin167.nightwave.ui.Playing
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.playback.playbackActivity

// Same process, main thread only. The WebView lives as long as the task, not beyond it.
object LocalMedia {
    var dispatch:((String,Int)->Unit)?=null
    var current:Now?=null
    var service:PlaybackService?=null
    var controls: Playing? = null
        private set
    fun update(n:Now?, state: Playing? = null){
        controls = if (n == null) null else state
        current=n
        service?.publish(n)
    }
}

class PlaybackService:Service(){
    private val ui=Handler(Looper.getMainLooper())
    private val idle=Runnable{stopSelf()}
    private lateinit var media:MediaSession
    private val channel="orbit.playback"
    private val manager by lazy{getSystemService(NotificationManager::class.java)}
    override fun onBind(i:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(channel,io.github.lizhongpin167.nightwave.ui.androidLabel(this,"Spotify 播放"),NotificationManager.IMPORTANCE_LOW))
        media=MediaSession(this,"NightWaveSpotify").apply{
            setSessionActivity(playbackActivity())
            setCallback(object:MediaSession.Callback(){
                private fun send(op:String,ms:Int=0){LocalMedia.dispatch?.invoke(op,ms)}
                override fun onPlay()=send("play")
                override fun onPause()=send("pause")
                override fun onSkipToNext()=send("next")
                override fun onSkipToPrevious()=send("previous")
                override fun onSeekTo(pos:Long)=send("seek",pos.coerceIn(0,Int.MAX_VALUE.toLong()).toInt())
                override fun onStop()=send("pause")
            },ui)
            isActive=true
        }
        LocalMedia.service=this
    }
    override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
        val action = i?.action
        if (action != null) {
            // Ignore a stale tap after disconnect or after the player has changed state.
            if (!foreground) stopSelf(startId)
            else if (action in buttons) LocalMedia.dispatch?.invoke(action, 0)
            return START_NOT_STICKY
        }
        if (!foreground) publish(LocalMedia.current)
        if(LocalMedia.dispatch==null)stopSelf()
        return START_NOT_STICKY
    }
    private val scope = MainScope()
    private var artworkJob: Job? = null
    private var artwork: Bitmap? = null

    private fun publishMetadata(row: Row) {
        val data = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, row.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, row.subtitle)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, row.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, row.duration.toLong())
        artwork?.let { data.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        media.setMetadata(data.build())
    }

    private fun requestArtwork(row: Row) {
        val url = row.image?.takeIf { it.startsWith("https://i.scdn.co/") } ?: return
        artworkJob = scope.launch {
            val request = ImageRequest.Builder(applicationContext)
                .data(url).size(384).allowHardware(false).build()
            val image = withContext(Dispatchers.IO) {
                imageLoader.execute(request).drawable?.toBitmap()
            } ?: return@launch
            // A late image must never overwrite the next song's notification.
            if (last?.row != row) return@launch
            artwork = image
            publishMetadata(row)
            manager.notify(31, notification(last))
            stage("media artwork="+image.width+"x"+image.height)
        }
    }

    private var foreground = false
    private var buttons = emptyList<String>()
    private fun controlAction(op: String): Notification.Action {
        val (icon, label) = when (op) {
            "previous" -> android.R.drawable.ic_media_previous to R.string.nw_media_previous
            "next" -> android.R.drawable.ic_media_next to R.string.nw_media_next
            "pause" -> android.R.drawable.ic_media_pause to R.string.nw_media_pause
            "play" -> android.R.drawable.ic_media_play to R.string.nw_media_play
            else -> error("Unknown playback control")
        }
        val intent = Intent(this, PlaybackService::class.java).setAction(op)
        val pending = PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), pending).build()
    }
    private fun notification(n:Now?)=Notification.Builder(this,channel)
        .setSmallIcon(R.drawable.ic_nw_media).setContentTitle(n?.row?.title?:ENGINE_NAME)
        .setContentText(n?.row?.subtitle?:"Spotify").setOnlyAlertOnce(true)
        .setCategory(Notification.CATEGORY_TRANSPORT)
        .setSubText(n?.row?.album?.takeIf { it.isNotBlank() } ?: "Spotify")
        .setLargeIcon(artwork)
        .apply { buttons.forEach { addAction(controlAction(it)) } }
        .setStyle(Notification.MediaStyle().setMediaSession(media.sessionToken)
            .setShowActionsInCompactView(*IntArray(buttons.size) { it }))
        .setContentIntent(playbackActivity())
        .build()
    private var last:Now?=null
    fun publish(n:Now?){
        val songChanged=n?.row!=last?.row
        val nextButtons = LocalMedia.controls.localMediaButtons()
        val changed = !foreground || songChanged || n?.playing != last?.playing || buttons != nextButtons
        buttons = nextButtons
        last=n
        if(songChanged){
            artworkJob?.cancel()
            artwork=null
            if(n==null)media.setMetadata(null) else publishMetadata(n.row)
        }
        var actions = 0L
        if ("pause" in buttons || "play" in buttons)
            actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE
        if ("next" in buttons) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if ("previous" in buttons) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (LocalMedia.controls?.capabilities?.canSeek == true) actions = actions or PlaybackState.ACTION_SEEK_TO
        media.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(when(n?.playing){true->PlaybackState.STATE_PLAYING;false->PlaybackState.STATE_PAUSED;null->PlaybackState.STATE_BUFFERING},
                n?.pos?.toLong()?:0L,if(n?.playing==true)1f else 0f).build())
        if (changed) {
            ui.removeCallbacks(idle)
            if(n?.playing!=true)ui.postDelayed(idle,if(n==null)30000L else 180000L)
            if (foreground) manager.notify(31, notification(n))
            else {
                startForeground(31, notification(n))
                foreground = true
            }
            if (songChanged && n != null) requestArtwork(n.row)
        }
    }
    override fun onDestroy(){
        ui.removeCallbacksAndMessages(null)
        LocalMedia.service=null
        scope.cancel()
        media.release()
        super.onDestroy()
    }
}
