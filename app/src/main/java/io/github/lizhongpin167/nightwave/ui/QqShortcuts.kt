package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.qq.QqKind

private val shortcuts = listOf(
    QqKind.RECOMMENDED to R.string.q4_picks, QqKind.RANKS to R.string.q4_charts,
    QqKind.NEW_SONGS to R.string.q4_new_tracks, QqKind.NEW_ALBUMS to R.string.q4_releases
)

@Composable internal fun QqShortcuts(hub: QqHub, close: () -> Unit) {
    val explore: (QqKind) -> Unit = { close(); hub.explore(it) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val paired = maxWidth < 296.dp
        if (maxWidth >= 720.dp) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Feature(explore, hub.homeArtwork.daily, Modifier.weight(1f).fillMaxHeight())
                Feature(explore, hub.homeArtwork.radio, Modifier.weight(1f).fillMaxHeight())
                ShelfIcons(explore, true, Modifier.weight(1.35f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Feature(explore, hub.homeArtwork.daily, Modifier.weight(1f).fillMaxHeight())
                    Feature(explore, hub.homeArtwork.radio, Modifier.weight(1f).fillMaxHeight())
                }
                ShelfIcons(explore, paired, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable private fun Feature(explore: (QqKind) -> Unit, tile: QqHomeArtwork.Tile, modifier: Modifier) {
    val daily = tile.kind == QqKind.DAILY
    val cover = tile.cover
    val decoded = remember(tile, cover) { mutableStateOf(false) }
    val belowTitle = 86.dp
    val shape = waveShape(22.dp)
    val label = word(if (daily) R.string.q4_daily else R.string.q4_radio)
    val sky = if (daily) listOf(Color(0xff302754), Color(0xff805680), Color(0xfff7a184))
        else listOf(Color(0xff102944), Color(0xff176079), Color(0xff44b3aa))
    Box(modifier.surfacePull(shape).glassPanel(shape, MaterialTheme.colorScheme.surface)
        .background(Brush.verticalGradient(sky), alpha = .96f)
        .waveClick(label) { explore(tile.kind) }) {
        if (!decoded.value) Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            // The drawing never enters the label, even with a tall translation.
            val unit = minOf(w / 155f, 82.dp.toPx() / 90f)
            val origin = Offset(w - 82f * unit, h - 35f * unit)
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(.3f), Color.Transparent), origin, h*.66f),
                h*.66f, origin)
            repeat(16) {
                drawCircle(Color.White.copy(.48f), unit * (.45f + it%3 * .18f),
                    Offset(w * ((it*37+17)%100)/100f, h * (.32f + (it*13%60)/100f)))
            }
            translate(w - 155f * unit, h - 90f * unit) {
                scale(unit, pivot = Offset.Zero) {
                    if (daily) daybreak() else receiver()
                }
            }
        }
        if (cover != null) key(tile, cover) {
            AsyncImage(cover, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                onSuccess = { decoded.value = true }, onError = { tile.onError(cover) })
            if (decoded.value) Canvas(Modifier.matchParentSize()) {
                // Even a wrapped title on an all-white cover stays in the darkest band.
                val shade = if (daily) Color(0xaf1a102b) else Color(0xaf071924)
                drawRect(Brush.verticalGradient(listOf(shade, Color.Transparent),
                    startY = (size.height - belowTitle.toPx()).coerceAtLeast(0f)))
            }
        }
        Text(label, Modifier.padding(start = 14.dp, top = 11.dp, end = 10.dp, bottom = belowTitle),
            fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

private val ice = Color(0xffc4fff0)
private val ink = Color(0xff0d3145)

private fun DrawScope.star(x: Float, y: Float, radius: Float) {
    drawPath(Path().apply {
        moveTo(x, y - radius)
        quadraticTo(x,y,x + radius,y)
        quadraticTo(x,y,x,y + radius)
        quadraticTo(x,y,x - radius,y)
        quadraticTo(x,y,x,y - radius)
    }, Color.White)
}

private fun DrawScope.daybreak() {
    val sun = Offset(96f, 62f)
    drawCircle(Brush.sweepGradient(listOf(Color(0xff221635), Color(0xff9173ac), Color(0xff281b49),
        Color(0xff13132e), Color(0xff5e5789), Color(0xff10102a), Color(0xff221635)), sun), 52f, sun)
    drawCircle(Color(0xfff8d1f0), 52f, sun, style = Stroke(1.1f))
    repeat(9) { drawCircle(Color.White.copy(.18f), 26f + it * 2.8f, sun, style = Stroke(.6f)) }
    drawCircle(Brush.verticalGradient(listOf(Color(0xffffedb9), Color(0xffff8569)), 40f, 82f), 22f, sun)
    drawCircle(Color(0xff38254a), 4f, sun)
    drawPath(Path().apply {
        moveTo(-400f, 88f); lineTo(0f, 53f); lineTo(19f, 47f); lineTo(48f, 65f)
        lineTo(55f, 63f); lineTo(93f, 80f); lineTo(130f, 66f); lineTo(155f, 72f)
        lineTo(155f, 105f); lineTo(-400f, 105f); close()
    }, Brush.verticalGradient(listOf(Color(0xffad7697),Color(0xff483c77)),47f,92f))
    drawPath(Path().apply {
        moveTo(-400f, 80f); lineTo(0f, 63f); lineTo(24f, 68f); lineTo(63f, 85f)
        lineTo(81f, 83f); lineTo(102f, 75f); lineTo(119f, 74f); lineTo(155f, 50f)
        lineTo(155f, 101f); lineTo(-400f, 101f); close()
    }, Color(0xff29264e))
    star(43f, 29f, 7f); star(135f, 13f, 4f)
}

private fun DrawScope.receiver() {
    val hinge = Offset(113f, 36f)
    drawLine(ice, hinge, Offset(74f, 8f), 2f)
    drawCircle(ice, 3f, Offset(74f,8f))
    for (r in listOf(11f,17f,23f)) {
        drawArc(ice.copy(.83f), -91f, 70f, false, Offset(111f-r,31f-r), Size(r*2,r*2),
            style = Stroke(2.3f, cap = StrokeCap.Round))
    }
    rotate(-8f, Offset(88f, 58f)) {
        drawRoundRect(ink.copy(.65f), Offset(37f, 38f), Size(103f, 64f), CornerRadius(13f))
        drawRoundRect(Brush.linearGradient(listOf(ice, Color(0xff37c6b9)), Offset(37f,32f),Offset(130f,93f)),
            Offset(33f, 31f), Size(102f, 65f), CornerRadius(12f))
        drawRoundRect(ice, Offset(33f,31f), Size(102f,65f), CornerRadius(12f), style = Stroke(1.3f))
        drawRoundRect(ink, Offset(42f,40f), Size(84f,15f), CornerRadius(5f))
        repeat(19) {
            val x = 48f+4f*it
            drawLine(ice, Offset(x,44f),Offset(x,if(it%3==0)51f else 48f),1f)
        }
        drawLine(Color(0xffffa175),Offset(80f,41f),Offset(80f,54f),3f)
        repeat(8) { val x = 46f+5f*it
            drawLine(ink.copy(.83f),Offset(x,65f), Offset(x,83f), 2.6f, StrokeCap.Round) }
        drawCircle(ink,14f,Offset(110f,74f))
        drawCircle(Brush.linearGradient(listOf(Color(0xfffff6ce),Color(0xfffa9b68)),
            Offset(102f,64f),Offset(115f,84f)),11f,Offset(110f,73f))
        drawLine(ink, Offset(114f,69f), Offset(118f,65f),2f)
    }
    star(25f,32f,6f); star(42f,17f,3f)
}

@Composable private fun ShelfIcons(explore: (QqKind) -> Unit, paired: Boolean, modifier: Modifier) {
    Column(modifier.glassPanel(waveShape(22.dp), MaterialTheme.colorScheme.surface)
        .padding(4.dp), verticalArrangement = Arrangement.Center) {
        for (group in shortcuts.chunked(if (paired) 2 else 4)) {
            Row(Modifier.fillMaxWidth()) {
                for ((kind, caption) in group) {
                    val label = word(caption)
                    val cell = Modifier.weight(1f).waveClick(label) { explore(kind) }.padding(5.dp)
                    if (paired) Row(cell.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Emblem(kind)
                        Text(label, Modifier.padding(start = 5.dp), fontSize = 13.sp, lineHeight = 16.sp)
                    } else Column(cell, horizontalAlignment = Alignment.CenterHorizontally) {
                        Emblem(kind)
                        Text(label, Modifier.padding(top = 4.dp), fontSize = 12.sp, lineHeight = 15.sp,
                            textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable private fun Emblem(kind: QqKind) {
    Canvas(Modifier.size(34.dp)) {
        scale(size.width/36f, pivot = Offset.Zero) {
            when (kind) {
                QqKind.RECOMMENDED -> {
                    rotate(-13f, Offset(18f,18f)) { drawRoundRect(Color(0xff908ae7), Offset(4f,5f), Size(23f,25f), CornerRadius(6f)) }
                    drawRoundRect(Brush.verticalGradient(listOf(Color(0xffc5bdff), Color(0xff7266d6)),6f,32f),
                        Offset(9f,6f),Size(23f,26f),CornerRadius(6f))
                    drawLine(Color.White, Offset(21f,23f), Offset(21f,13f),2.4f)
                    drawLine(Color.White, Offset(20f,13f), Offset(26f,14f),3.4f)
                    drawCircle(Color.White,3.6f,Offset(18.5f,23f))
                }
                QqKind.RANKS -> {
                    listOf(14f, 4f, 10f).forEachIndexed { i, top ->
                        drawRoundRect(Brush.verticalGradient(listOf(Color(0xffffe49c),Color(0xfffe8445)),top,32f),
                            Offset(4f+10f*i,top),Size(8f,31f-top),CornerRadius(3f))
                    }
                }
                QqKind.NEW_SONGS -> {
                    val c = Offset(17f,19f)
                    drawCircle(Brush.sweepGradient(listOf(Color(0xff4c8cef),ice,Color(0xff49cde4),
                        Color(0xffa4e8ff),Color(0xff4c8cef)),c),14f,c)
                    drawCircle(ink,6f,c); drawCircle(ice,2f,c); star(27f,9f,8f)
                }
                QqKind.NEW_ALBUMS -> {
                    drawCircle(Color(0xff49334d),12f,Offset(23f,16f))
                    drawCircle(Color(0xffffa6b1),5f,Offset(23f,16f))
                    drawRoundRect(Brush.verticalGradient(listOf(Color(0xffffb0ba),Color(0xffdb4975)),8f,32f),
                        Offset(3f,8f),Size(24f,24f),CornerRadius(5f))
                    drawCircle(Color.White.copy(.76f),6.5f,Offset(15f,20f),style=Stroke(2f))
                }
                else -> Unit
            }
        }
    }
}
