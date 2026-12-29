package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
    Entry(Icons.Outlined.WorkspacePremium, word(R.string.qq_benefits), label.orEmpty()) { detail = true }
    if (detail) VoyageDialog(onDismissRequest = { detail = false },
        title = { Text(word(R.string.qq_benefits)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    syncing && info == null -> CircularProgressIndicator()
                    info == null -> Text(word(R.string.qq_no_profile))
                    label != null -> {
                        MembershipBadge(label, info.tier == MusicMembership.SUPER_VIP, info.green,
                            Modifier.widthIn(max = 200.dp))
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

@Composable private fun MembershipBadge(label: String, gold: Boolean, green: Boolean, modifier: Modifier) {
    val light = when {
        gold -> Color(0xffffdf92)
        green -> Color(0xff85ffc0)
        else -> Color(0xff92f8ee)
    }
    val gem = when {
        gold -> Color(0xffff9b29)
        green -> Color(0xff08c572)
        else -> Color(0xff00b9bc)
    }
    val base = if (gold) Color(0xff371f20) else Color(0xff0d2538)
    val shape = RoundedCornerShape(8.dp)
    val plate = Brush.linearGradient(listOf(lerp(base, gem, .34f), base, lerp(base, gem, .17f)))
    val rim = Brush.linearGradient(listOf(Color.White.copy(.92f), light.copy(.20f), light.copy(.66f)))
    Row(modifier.clearAndSetSemantics { contentDescription = label }
        .background(plate, shape).border(.85.dp, rim, shape)
        .padding(start = 5.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(18.dp)) {
            scale(size.minDimension / 20f, pivot = Offset.Zero) {
                val left = Offset(1f, 8f)
                val right = Offset(19f, 8f)
                val crown = Offset(10f, 3f)
                val a = Offset(7f, 8f)
                val b = Offset(13f, 8f)
                val tip = Offset(10f, 17.5f)
                val path = Path()
                fun facet(p: Offset, q: Offset, r: Offset, color: Color) {
                    path.reset()
                    path.moveTo(p.x, p.y); path.lineTo(q.x, q.y); path.lineTo(r.x, r.y); path.close()
                    drawPath(path, color)
                }
                facet(left, Offset(5f, 3f), crown, light)
                facet(left, crown, a, gem)
                facet(right, Offset(15f, 3f), crown, gem)
                facet(right, crown, b, light)
                facet(a, crown, b, Color.White)
                facet(left, a, tip, gem)
                facet(a, b, tip, light)
                facet(b, right, tip, lerp(gem, base, .35f))
                drawLine(Color.White.copy(.88f), left, right, .7f)
            }
        }
        Text(if (gold) "SVIP" else label, color = light, fontSize = 12.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
