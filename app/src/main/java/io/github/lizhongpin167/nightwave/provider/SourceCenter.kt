package io.github.lizhongpin167.nightwave.provider

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

internal val MusicSource.pickerIcon: Int
    get() = if (this == MusicSource.LOCAL) R.drawable.local_music_mark else cover

@Composable internal fun SourceCenter(current: MusicSource?, requested: MusicSource?, appearance: Appearance,
    active: MusicProvider?, close: () -> Unit, confirm: (MusicSource) -> Unit) {
    var savedChoice by rememberSaveable(current, requested) { mutableStateOf(requested ?: current ?: MusicSource.LOCAL) }
    val choice = savedChoice.takeIf { it.selectable } ?: current?.takeIf { it.selectable } ?: MusicSource.LOCAL
    NightWaveTheme(appearance, "") { _, _, blur ->
        LibrarySurface("", appearance, blur) {
            val reason = if (current == choice) null else active?.blockedReason
            SourceLayout(word(R.string.switch_provider), if (current == null) null else close, hero = {
                androidx.compose.animation.Crossfade(choice,
                    animationSpec=LocalNightMotion.current.transition(320),label="source horizon") { source ->
                    SourceArt(source, when {
                        source == current -> active?.summary ?: "正在使用"
                        requested == source -> "打开分享链接"
                        source == MusicSource.LOCAL -> word(R.string.service_local_intro)
                        source == MusicSource.QQ -> word(R.string.qq_intro)
                        source == MusicSource.KUGOU -> word(R.string.kg_intro)
                        else -> source.detail
                    })
                }
            }, action = {
                NightButton({ confirm(choice) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    enabled = reason == null) {
                    Text(if (current == choice) displayLabel("完成") else language().res.getString(
                        if (requested == choice) R.string.service_open_in else R.string.service_switch_to,
                        displayLabel(choice.title)), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }) {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MusicSource.available.forEach { item ->
                        val detail = if (item == current) R.string.service_current else when (item) {
                            MusicSource.LOCAL -> R.string.service_local
                            MusicSource.SPOTIFY -> R.string.service_spotify
                            MusicSource.QQ -> R.string.qq_short
                            MusicSource.KUGOU -> R.string.kg_search
                            MusicSource.APPLE -> R.string.service_apple
                        }
                        ListeningCard(item.title, word(detail), item.pickerIcon, item == choice,
                            MaterialTheme.colorScheme.primary, appearance.motion, compact = true) { savedChoice = item }
                    }
                }
                SourceNote(word(when (choice) {
                    MusicSource.LOCAL -> R.string.service_help
                    MusicSource.SPOTIFY -> R.string.service_spotify_help
                    MusicSource.QQ -> R.string.service_qq_help
                    MusicSource.KUGOU -> R.string.kg_help
                    MusicSource.APPLE -> R.string.service_apple
                }))
                val notice = reason ?: when {
                    requested != null && choice != requested -> "选择其他音源将取消打开这条分享。"
                    current == MusicSource.SPOTIFY && choice != current -> "切换后，夜航会为您保留 Spotify 的授权。"
                    else -> null
                }
                if (notice != null) SourceNote(notice)
            }
        }
    }
}

@Composable internal fun SourceNote(message: String) {
    Text(displayLabel(message), color = LocalContentColor.current.copy(alpha = .74f), fontSize = 14.sp, lineHeight = 21.sp)
}

@Composable private fun SourceLayout(
    title: String, close: (() -> Unit)?, hero: @Composable () -> Unit,
    action: @Composable () -> Unit, body: @Composable ColumnScope.() -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp
        val short = maxHeight < 500.dp
        Column(Modifier.widthIn(max = if (wide) 1040.dp else 520.dp).fillMaxSize()
            .padding(horizontal = if (wide) 22.dp else 16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (short) 48.dp else 60.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                    fontSize = if (wide) 24.sp else 22.sp, lineHeight = 27.sp)
                if (close != null) WaveTextButton(close) { Text(word(R.string.cancel)) }
            }
            val list: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier) {
                    Column(Modifier.weight(1f, fill = !wide).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!wide) hero()
                        body()
                    }
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) { action() }
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(.84f)) { hero() }
                    list(Modifier.weight(1.16f))
                }
            } else list(Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable internal fun SourceArt(source: MusicSource, subtitle: String) {
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))) {
        val tall = LocalTablet.current && maxWidth > 330.dp && maxHeight > 300.dp
        val local = source == MusicSource.LOCAL
        val targetSize = if (tall) 160.dp else 98.dp
        val diameter = if (local) minOf(targetSize, maxWidth * .4f) else targetSize
        Box(Modifier.fillMaxWidth().heightIn(min = if (tall) 262.dp else 128.dp), contentAlignment = Alignment.BottomStart) {
            SourceHorizon(source, Modifier.matchParentSize())
            val inset = if (tall) 34.dp else 12.dp
            val anchor = Modifier.align(Alignment.TopEnd).padding(end = inset,
                top = if (tall) 28.dp else 12.dp).size(diameter)
            val symbol = painterResource(source.pickerIcon)
            // SourceHorizon already lights the local tile. A second, bounded blur
            // would fill its transparent corners with a pale square.
            if (!local) {
                Image(symbol, null, anchor.blur(20.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded), alpha = .48f)
                Image(symbol, null, anchor.clip(CircleShape), alpha = .84f)
            }
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                listOf(Color(0x96040b21), Color.Transparent))).background(Brush.verticalGradient(
                0f to Color.Transparent, .42f to Color.Transparent, 1f to Color(0xe0060d23))))
            // Keep the white tile above the scrim and out of the text column.
            if (local) Image(symbol, null, anchor)
            val caption = if (local) Modifier.fillMaxWidth().padding(end = diameter + inset)
                else Modifier.fillMaxWidth(if (tall) .94f else .74f)
            Column(caption.padding(horizontal = 18.dp, vertical = 15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(displayLabel(source.title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 27.sp)
                Text(displayLabel(subtitle), color = Color(0xffe1efff), fontSize = 14.sp)
            }
        }
    }
}

@Composable private fun SourceHorizon(source: MusicSource, modifier: Modifier) {
    val (dusk, light) = when (source) {
        MusicSource.LOCAL -> Color(0xff172b66) to Color(0xff88caff)
        MusicSource.SPOTIFY -> Color(0xff052a30) to Color(0xff43ed9a)
        MusicSource.QQ -> Color(0xff064459) to Color(0xffffe478)
        MusicSource.KUGOU -> Color(0xff093174) to Color(0xff46caff)
        MusicSource.APPLE -> Color(0xff532356) to Color(0xfffea9d7)
    }
    Canvas(modifier.background(dusk)) {
        val w = size.width
        val h = size.height
        val pole = Offset(.78f * w, .38f * h)
        val glow = if (source == MusicSource.QQ) Color(0xff00debb) else light
        drawRect(Brush.radialGradient(listOf(glow.copy(.68f), Color.Transparent), pole, w * .80f))
        when (source) {
            MusicSource.SPOTIFY -> repeat(22) { i ->
                val x = i * w / 22
                val height = h * (.32f + .22f * kotlin.math.sin(i * .54f))
                drawLine(light.copy(.35f), Offset(x, h * .52f - height / 2),
                    Offset(x, h * .52f + height / 2), 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            }
            MusicSource.QQ, MusicSource.KUGOU -> repeat(12) { i ->
                val path = Path().apply {
                    moveTo(0f, h * (.15f + i * .055f))
                    cubicTo(w * .26f, -.36f * h, w * .56f, h * (1.32f + i * .02f), w, h * (.18f + i * .045f))
                }
                drawPath(path, light.copy(if (i == 4) .8f else .28f), style = Stroke(.85.dp.toPx()))
            }
            else -> repeat(5) { i ->
                val y = h * (.34f + i * .105f)
                val ridge = Path().apply {
                    moveTo(0f, y)
                    lineTo(w * .19f, y - .16f * h)
                    lineTo(w * (.37f + .04f * i), y + .04f * h)
                    lineTo(w * .75f, y - .12f * h)
                    lineTo(w, y + .05f * h)
                    lineTo(w, h); lineTo(0f, h); close()
                }
                drawPath(ridge, dusk.copy(.48f))
            }
        }
        repeat(38) { i ->
            drawCircle(Color.White.copy(.48f), if (i % 5 == 0) 1.dp.toPx() else .5.dp.toPx(),
                Offset(w * ((i * 89) % 137) / 137f, h * ((i * i * 7) % 113) / 113f))
        }
    }
}
