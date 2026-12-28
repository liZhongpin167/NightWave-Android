package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.*
import kotlin.random.Random

private val ice = Color(0xff83e7ff)
private val lilac = Color(0xffbf9aff)
private val pearl = Color(0xffffc9ea)

// The sky and each depth of stars are recorded separately. Only layer transforms
// change on a frame; no random generation, full-screen blur or list recomposition.
@Composable internal fun NightSky(
    modifier: Modifier, tint: Color = MaterialTheme.colorScheme.primary, light: Boolean = false
) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val moving = LocalNightMotion.current.decorative && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    Box(modifier.clipToBounds().drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height
        val night = if (light) Brush.verticalGradient(listOf(Color(0xfff4f8ff),Color(0xfff0f4ff),Color(0xfffafbff)))
            else Brush.verticalGradient(listOf(Color(0xff060c20),Color(0xff101e43),Color(0xff070a1d)))
        val east = Brush.radialGradient(listOf(ice.copy(.16f),Color.Transparent), Offset(w*.9f,h*.28f),w*.62f)
        val west = Brush.radialGradient(listOf(tint.copy(.24f),Color.Transparent), Offset(w*.17f,h*.58f),w*.55f)
        onDrawBehind { drawRect(night); drawRect(east); drawRect(west) }
    }) {
        val drift = if (moving) rememberInfiniteTransition(label="night sky") else null
        repeat(2) { depth ->
            val phase = drift?.animateFloat(0f, 1f, infiniteRepeatable(
                tween(if (depth==0) 23500 else 15400, easing=FastOutSlowInEasing), RepeatMode.Reverse
            ), label="starlight")
            Spacer(Modifier.matchParentSize().graphicsLayer {
                val t = (phase?.value ?: .5f) - .5f
                translationX = (if (depth==0) 36.dp else 74.dp).toPx() * t
                translationY = (if (depth==0) -16.dp else -42.dp).toPx() * t
            }.drawWithCache {
                val random = Random(27+depth)
                val count = (size.width*size.height/110.dp.toPx().pow(2)).toInt().coerceIn(28,110)
                val stars = List(count) { Offset(random.nextFloat()*size.width, random.nextFloat()*size.height) }
                val ink = if(light) tint else Color.White
                val halo = Brush.radialGradient(listOf(ice.copy(.32f), Color.Transparent),Offset.Zero,11.dp.toPx())
                onDrawBehind {
                    stars.forEachIndexed { i, p ->
                        val opacity = (.18f+i%6*.09f) * if (depth==0) .65f else 1f
                        drawCircle(ink,(.46f + i%5*.13f).dp.toPx(),p,alpha=opacity)
                        if (!light && depth==1 && i%13==4) {
                            translate(p.x,p.y) { drawCircle(halo,11.dp.toPx(),Offset.Zero) }
                            star(p,3.6.dp.toPx(),.76f)
                        }
                    }
                }
            })
        }
    }
}

// Observe the initial pass, never consume a down or a move: sliders, scrolling and back still own their gestures.
@Composable internal fun Modifier.touchLight(enabled: Boolean, color: Color): Modifier {
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    val bloom = remember { Animatable(1f) }
    var point by remember { mutableStateOf(Offset.Zero) }
    return pointerInput(Unit) {
        awaitEachGesture {
            point = awaitFirstDown(false,PointerEventPass.Initial).position
            scope.launch {
                bloom.snapTo(0f)
                bloom.animateTo(1f,tween(630,easing=LinearOutSlowInEasing))
            }
        }
    }.drawWithCache {
        val radius = 102.dp.toPx()
        val halo = Brush.radialGradient(listOf(Color.White.copy(.86f),color.copy(.47f),
            color.copy(.13f),Color.Transparent),Offset.Zero,radius)
        onDrawWithContent {
            drawContent()
            val t = bloom.value
            if (t < 1f) translate(point.x,point.y) {
                scale(.26f+.74f*t, pivot=Offset.Zero) {
                    drawCircle(halo,radius,Offset.Zero,1-t)
                }
                drawCircle(color,radius*t*.83f,Offset.Zero,alpha=.68f*(1-t),style=Stroke(1.2.dp.toPx()))
                drawCircle(Color.White,radius*t*.46f,Offset.Zero,alpha=.47f*(1-t),style=Stroke(.75.dp.toPx()))
                repeat(8) { i ->
                    val a = i*PI/4
                    val d = radius*t*(.32f+.18f*(i%3))
                    drawCircle(Color.White,(2.1f*(1-t)).dp.toPx(), Offset(cos(a).toFloat()*d,sin(a).toFloat()*d))
                }
            }
        }
    }
}

private fun DrawScope.star(at: Offset, unit: Float, alpha: Float) {
    drawLine(Color.White, at-Offset(unit,0f),at+Offset(unit,0f),unit*.11f,alpha=alpha)
    drawLine(Color.White, at-Offset(0f,unit*.6f),at+Offset(0f,unit*.6f),unit*.1f,alpha=alpha)
    drawCircle(Color.White,unit*.18f,at,alpha=alpha)
}

// A narrow band, not a full-screen blur pass. The path and brushes are reused while light travels.
@Composable internal fun SeaMark(intro: State<Float>, light: State<Float>, tint: Color, modifier: Modifier, trackLight: Boolean = false) {
    val day = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() > .5f
    val mark = androidx.compose.ui.res.painterResource(io.github.lizhongpin167.nightwave.R.drawable.wave_launch)
    Spacer(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val cx = w*.5f
        val water = h*.74f
        val unit = min(h/185f,w/334f).coerceAtMost(1.45.dp.toPx())
        val glint = if (day) Color(0xff4354a1) else Color.White
        val hue = lerp(tint, if(day) Color(0xff164294) else lilac,.28f)
        val ink = Brush.horizontalGradient(0f to ice.copy(0f), .12f to hue, .36f to tint, .5f to glint,
            .62f to if(day) hue else pearl, .82f to tint, 1f to ice.copy(0f))
        val foam = Brush.radialGradient(listOf(Color.White, tint.copy(.64f),tint.copy(.14f),Color.Transparent),
            Offset.Zero, 36*unit)
        val halo = Brush.radialGradient(listOf(tint.copy(.42f),tint.copy(.12f),Color.Transparent),
            Offset(cx,water-44*unit),116*unit)
        val path = Path()
        val bars = floatArrayOf(24f,44f,54f,24f)
        onDrawBehind {
            val rise = intro.value
            val sweep = light.value
            val phase = 2f * PI.toFloat() * sweep
            drawCircle(halo,116*unit,Offset(cx,water-44*unit),rise)
            // Families of offset Béziers meet at the horizon, opening into silk at both edges.
            for (direction in 0..1) {
                val side = if(direction==0) -1f else 1f
                val sway = sin(phase+side)*.13f
                for (i in 0..19) {
                    val f = i/19f
                    val amplitude = unit*(.12f+rise*.88f)
                    val crest = (f-.65f+sway)*amplitude
                    path.reset()
                    path.moveTo(cx,water)
                    path.cubicTo(cx+side*w*.17f,water+crest*5,
                        cx+side*w*.23f,water-crest*126,cx+side*w*.34f,water-crest*64)
                    path.cubicTo(cx+side*w*.41f,water-crest*21,
                        cx+side*w*.46f,water+crest*62,cx+side*w*.5f,water+crest*54)
                    drawPath(path,ink,alpha=if(i==19) .82f else .08f+.24f*f,
                        style=Stroke(if(i==19) 1.25f*unit else .62f*unit))
                }
            }
            drawLine(ink,Offset(0f,water),Offset(w,water),unit*.76f,alpha=.63f)
            val comet = if(trackLight) scrubLightX(w,340.dp.toPx(),26.dp.toPx(),sweep) else (sweep*1.22f-.11f)*w
            translate(comet,water) {
                drawCircle(foam,36*unit,Offset.Zero,.9f)
                star(Offset.Zero,12f*unit,.95f)
            }
            // The same 108-unit foreground as the launcher and Android splash, without the tile.
            val scale = 1.86f * unit
            val yMark = water - 65f * unit * rise
            if (rise > 0f) {
                val side = 108f * scale * (.66f + rise*.34f)
                translate(cx-side/2f,yMark-side/2f) { with(mark) { draw(Size(side,side),alpha=rise) } }
                translate(cx+24f*scale,yMark-19*scale) {
                    drawCircle(foam,36*unit,Offset.Zero,rise*(.22f+.17f*sin(phase)))
                }
            }
            bars.forEachIndexed { i, length ->
                val t = ((rise-.072f*i)/.78f).coerceIn(0f,1f)
                val x = cx+(i-1.5f)*15.5f*scale
                for (j in 1..9) {
                    val p = Offset(x+sin(j*1.7f+phase)*unit*2,water+j*unit*(1.65f+length/22))
                    drawLine(tint,p-Offset(unit*4,0f),p+Offset(unit*4,0f),1.5f*unit,
                        StrokeCap.Round,alpha=(10-j)*.027f*t)
                }
            }
            for (i in 1..24) {
                val t = (rise*1.44f-i%6*.07f).coerceIn(0f,1f)
                val x = cx+cos(i*2.4f)*unit*(30+i*3)*t
                val y = water-sin(t*PI.toFloat())*unit*(18+i%9*7)
                drawCircle(ice,1.6f*unit,Offset(x,y),alpha=sin(t*PI.toFloat()).coerceAtLeast(0f))
            }
        }
    })
}

// Shared primary actions keep Material button semantics, ripple, disabled state
// and minimum touch size. Miuix keeps the native filled/tonal treatment.
@Composable internal fun NightButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding, tonal: Boolean = false,
    light: State<Float>? = null, accent: Color = MaterialTheme.colorScheme.primary,
    glass: Boolean = !LocalMiuix.current, content: @Composable RowScope.() -> Unit
) {
    val colors = when {
        glass && enabled -> ButtonDefaults.buttonColors(containerColor=Color.Transparent, contentColor=Color.White)
        tonal -> ButtonDefaults.filledTonalButtonColors()
        else -> ButtonDefaults.buttonColors()
    }
    val surface = if (glass && enabled) modifier.fluid().clip(CircleShape)
        .lightEdge(light, accent, tonal).actionGlass(intensity = .93f) else modifier
    // A transparent material surface must not cast a second shadow over the glass.
    Button(tapped(onClick), surface, enabled=enabled, colors=colors,
        elevation = if (glass) null else ButtonDefaults.buttonElevation(),
        contentPadding=contentPadding, content=content)
}

// Moving specular highlight stays clipped to the CTA, including during press deformation.
private fun Modifier.lightEdge(light: State<Float>?, accent: Color, tonal: Boolean) = drawWithCache {
    val h = size.height
    val radius = CornerRadius(h*.5f)
    val tint = Brush.linearGradient(listOf(lerp(Color(0xff21395f),accent,.28f),
        lerp(Color(0xff472862),accent,.32f),lerp(Color(0xff16456a),accent,.27f)))
    val rim = Brush.verticalGradient(listOf(Color.White.copy(.33f),accent.copy(.07f),accent.copy(.34f)))
    val shine = Brush.radialGradient(listOf(Color.White,ice.copy(.46f),ice.copy(alpha = 0f)),
        Offset.Zero,(h*1.15f).coerceAtLeast(1f))
    val line = Stroke(2.dp.toPx())
    onDrawBehind {
        // Keep the capsule visible even when the underlying album has a black patch.
        drawRoundRect(Color(0xff526689), cornerRadius = radius, alpha = if (tonal) .38f else .58f)
        drawRoundRect(tint,cornerRadius=radius,alpha=if (tonal) .39f else .56f)
        drawRoundRect(rim,cornerRadius=radius,style=line)
        val x = (size.width+2*h)*(light?.value ?: .28f)-h
        translate(x,0f) {
            drawCircle(shine,h*1.15f,Offset.Zero,.3f)
            drawRoundRect(shine,Offset(-x,0f),size,radius,style=line)
        }
    }
}

// The demo slider is centered in a widthIn(max=340.dp) box with 26.dp horizontal padding.
internal fun scrubLightX(width: Float, limit: Float, inset: Float, progress: Float): Float {
    val track = (minOf(width,limit) - inset*2).coerceAtLeast(0f)
    return (width-track)*.5f + track*progress.coerceIn(0f,1f)
}
