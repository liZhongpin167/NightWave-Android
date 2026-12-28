package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lladlam.melox.core.provider.qqmusic.MusicMembership
import com.lladlam.melox.core.provider.qqmusic.musicToday
import io.github.lizhongpin167.nightwave.BuildConfig
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.qq.QqShelf
import kotlinx.coroutines.delay

@Composable internal fun QqBenefits(shelf: QqShelf, syncing: Boolean) {
    var detail by remember { mutableStateOf(false) }
    val info = shelf.benefits
    val end = info?.expires
    var today by remember(end) { mutableStateOf(musicToday()) }
    LaunchedEffect(end) {
        while (end != null && end >= today) {
            delay(60_000)
            today = musicToday()
        }
    }
    val label = when {
        info == null || (end != null && end < today) -> null
        info.tier == MusicMembership.SUPER_VIP -> word(R.string.qq_super)
        info.green -> word(R.string.qq_green)
        info.tier == MusicMembership.VIP -> "VIP"
        else -> null
    }
    val until = if (label == null || end == null) null else if (end == today) word(R.string.qq_today)
        else word(R.string.qq_until) + " " + end
    val playlists = word(R.string.playlists) + " · " + shelf.lists.size
    Column(Modifier.fillMaxWidth().waveClick(word(R.string.qq_benefits)) { detail = true }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val space = maxWidth
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(shelf.name.ifBlank { word(R.string.qq_title) }, Modifier.weight(1f, fill = false),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                if (label != null) {
                    Spacer(Modifier.width(8.dp))
                    val tint = if (info?.tier == MusicMembership.SUPER_VIP) Color(0xffffdea1) else Color(0xff92eed1)
                    Text("◆ " + label, Modifier.widthIn(max = space * .63f)
                        .background(tint, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp),
                        color = Color(0xff102829), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(until ?: playlists, fontSize = 13.sp,
            color = LocalContentColor.current.copy(alpha = .72f))
    }
    if (detail) VoyageDialog(onDismissRequest = { detail = false },
        title = { Text(word(R.string.qq_benefits)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    syncing && info == null -> CircularProgressIndicator()
                    info == null -> Text(word(R.string.qq_no_profile))
                    label != null -> {
                        Text(if (label == "VIP") word(R.string.qq_vip) else label)
                        if (until != null) Text(until + (info.expiryClock?.let {
                            "  " + it.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")) + " (UTC+8)"
                        } ?: ""))
                        Text(playlists)
                    }
                    info.tier == MusicMembership.STANDARD -> Text(word(R.string.qq_standard))
                    else -> Text(word(R.string.qq_unknown))
                }
                if (BuildConfig.DEBUG && info != null) {
                    Text(word(R.string.qq_fields) + ": " + info.signals.ifBlank { word(R.string.qq_no_fields) },
                        fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }, confirmButton = { WaveTextButton({ detail = false }) { Text(word(R.string.done)) } })
}
