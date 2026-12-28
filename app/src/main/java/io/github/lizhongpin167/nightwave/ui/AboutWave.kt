package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.BuildConfig
import io.github.lizhongpin167.nightwave.R

internal const val ABOUT_TITLE = "关于夜航"

// Settings only: the local stack opens a page, Orbit presents a sheet.
@Composable internal fun AboutEntry(openPage: (() -> Unit)? = null) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val open = openPage ?: { visible = true }
    Entry(Icons.Outlined.Info, ABOUT_TITLE, BuildConfig.VERSION_NAME, open)
    if (visible) {
        val close = { visible = false }
        WaveSheet(close = close, frost = true, reading = true) {
            Column(Modifier.fillMaxWidth().heightIn(max = 674.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(word(R.string.about), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    WaveTextButton(close) { Text(word(R.string.done)) }
                }
                CompositionLocalProvider(LocalLibraryBottomPadding provides 0.dp) {
                    Box(Modifier.weight(1f)) { AboutWave() }
                }
            }
        }
    }
}

@Composable internal fun AboutWave() {
    val scheme = MaterialTheme.colorScheme
    val motion = LocalNightMotion.current
    val reveal = remember { Animatable(if (motion.enabled) 0f else 1f) }
    LaunchedEffect(motion.enabled) {
        if (motion.enabled) reveal.animateTo(1f, androidx.compose.animation.core.tween(480, easing=LinearOutSlowInEasing))
        else reveal.snapTo(1f)
    }
    val channel = when {
        BuildConfig.FORMAL_TRIAL -> word(R.string.up_trial)
        BuildConfig.BETA -> "Beta"
        BuildConfig.BUILD_TYPE == "preview" -> "Preview"
        BuildConfig.DEBUG -> "Debug"
        BuildConfig.PUBLIC_BETA -> word(R.string.up_beta)
        else -> "Stable"
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight - LocalLibraryBottomPadding.current < 690.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start=22.dp,end=22.dp,top=if(compact) 8.dp else 22.dp,
                bottom=24.dp + LocalLibraryBottomPadding.current),
            horizontalAlignment=Alignment.CenterHorizontally) {
            val iconSize = if (compact) 76.dp else 96.dp
            val shape = RoundedCornerShape(26)
            Box(Modifier.widthIn(max = 540.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (!LocalMiuix.current) Horizon(iconSize, scheme.primary)
                Box(Modifier.size(iconSize)
                    .drawBehind {
                        if (scheme.surface.luminance() > .55f) return@drawBehind
                        val radius=size.width*.5f+(if(compact)8.dp else 22.dp).toPx()
                        drawCircle(Brush.radialGradient(listOf(scheme.primary.copy(alpha=.36f*reveal.value),
                            scheme.primary.copy(alpha=0f)),center,radius),radius)
                    }.graphicsLayer {
                        alpha=reveal.value
                        scaleX=.84f+.16f*reveal.value
                        scaleY=scaleX
                    }.clip(shape).border(1.dp,Color.White.copy(alpha=.24f),shape)) {
                    Image(painterResource(R.drawable.starlight_bg),null,Modifier.matchParentSize())
                    Image(painterResource(R.drawable.wave_launch),null,Modifier.matchParentSize().graphicsLayer {
                        scaleX=1.18f;scaleY=1.18f
                    })
                    if(BuildConfig.BETA) Image(painterResource(R.drawable.beta_badge),null,
                        Modifier.matchParentSize().graphicsLayer {
                            scaleX=1.4f;scaleY=1.4f;translationX=size.width*.085f;translationY=size.height*.11f
                        })
                }
            }
            Spacer(Modifier.height(if (compact) 10.dp else 16.dp))
            Text(word(R.string.about_brand),fontSize=25.sp,fontWeight=FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(BuildConfig.VERSION_NAME + "  ·  Build " + BuildConfig.VERSION_CODE,
                    color = scheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false))
                Text(channel, color = scheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.border(1.dp, scheme.primary.copy(alpha=.75f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp))
            }
            Spacer(Modifier.height(if(compact) 14.dp else 20.dp))
            UpdatePanel()
            DeveloperCard()
        }
    }
}

// Draw behind the original app artwork; no background animation or extra bitmap.
@Composable private fun Horizon(height: Dp, accent: Color) {
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val w = size.width
        val y = size.height / 2
        val gradient = Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha=.7f),
            Color(0xff788bff), accent.copy(alpha=.7f), Color.Transparent))
        for (sign in listOf(-1f, 1f)) {
            val h = y * .48f * sign
            val path = Path().apply {
                moveTo(0f, y)
                cubicTo(.23f*w, y+h, .29f*w, y-h, .5f*w, y)
                cubicTo(.71f*w, y+h, .77f*w, y-h, w, y)
            }
            drawPath(path, gradient, alpha=.10f, style=Stroke(5.dp.toPx()))
            drawPath(path, gradient, alpha=.82f, style=Stroke(.85.dp.toPx()))
        }
    }
}
