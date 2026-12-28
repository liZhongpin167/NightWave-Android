package io.github.lizhongpin167.nightwave.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track

// This is the public song page, never a media URL or an account-scoped playback ticket.
internal fun qqSongPage(mid: String): String? =
    mid.takeIf { it.matches(Regex("[A-Za-z0-9]{1,64}")) }?.let { "https://y.qq.com/n/ryqq/songDetail/$it" }

private fun Context.openQqSong(page: String, appOnly: Boolean): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, page.toUri()).apply {
        if (appOnly) setPackage("com.tencent.qqmusic")
        addCategory(Intent.CATEGORY_BROWSABLE)
    }
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) { false }
      catch (_: SecurityException) { false }
}

@Composable internal fun QqDownloadDialog(track: Track, close: () -> Unit) {
    val context = LocalContext.current
    val page = qqSongPage(track.remoteId)
    var fallback by remember(track.id) { mutableStateOf(false) }
    var unavailable by remember(track.id) { mutableStateOf(page == null) }
    VoyageDialog(onDismissRequest = close,
        title = { Text(word(R.string.q7_download)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" · "),
                    color = MaterialTheme.colorScheme.primary)
                Text(word(when {
                    unavailable -> R.string.q7_no_handler
                    fallback -> R.string.q7_fallback
                    else -> R.string.q7_handoff
                }))
            }
        }, confirmButton = {
            if (!unavailable && page != null) WaveTextButton({
                if (context.openQqSong(page, !fallback)) close()
                else if (fallback) unavailable = true else fallback = true
            }) { Text(word(if (fallback) R.string.q7_song_page else R.string.q7_qq_open)) }
        }, dismissButton = {
            WaveTextButton(close) { Text(word(R.string.cancel)) }
        }, denseGlass = true)
}
