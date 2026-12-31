package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

internal object WaveIcons {
    // Both docks use the same solid silhouettes. The note and axle are real cutouts for both themes.
    val MiHome = symbol("MiHome", solid =
        "M10.37 1.99Q12 .53 13.63 1.99L22.07 9.64C23.37 10.82 22.92 12.55 21.48 13.04V20.03Q21.48 22.47 19.03 22.47H15.9Q15.05 22.47 15.05 21.63V16.1Q15.05 14.66 13.61 14.66H10.39Q8.95 14.66 8.95 16.1V21.63Q8.95 22.47 8.1 22.47H4.97Q2.52 22.47 2.52 20.03V13.04C1.08 12.55 .63 10.82 1.93 9.64Z")
    val MiLibrary = symbol("MiLibrary", solid =
        "M6.12 2.43Q6.12 1 7.61 1H16.39Q17.88 1 17.88 2.43Q17.88 3 17.28 3H6.72Q6.12 3 6.12 2.43Z" +
        "M3.96 5.62Q3.96 4.15 5.55 4.15H18.45Q20.04 4.15 20.04 5.62Q20.04 6.19 19.44 6.19H4.56Q3.96 6.19 3.96 5.62Z" +
        "M5.24 7.36H18.76Q22 7.36 22 10.6V19.76Q22 23 18.76 23H5.24Q2 23 2 19.76V10.6Q2 7.36 5.24 7.36Z" +
        "M9.51 16.68V12.61Q9.51 11.98 10.12 11.8L16.29 9.98Q17.02 9.77 17.02 10.53V16.77C17.02 19.32 12.83 20.13 12.83 17.81C12.83 16.37 14.14 15.31 15.55 15.52V12.71L10.98 14.05V17.99C10.98 20.8 6.77 21.58 6.77 19.14C6.77 17.63 8.09 16.51 9.51 16.68Z", evenOdd = true)
    val MiGear = symbol("MiGear", solid =
        "M10.89 1.13H13.11C14.19 1.13 14.55 1.71 14.87 2.8L15.15 3.75C15.51 4.96 16.76 5.69 18 5.39L19.07 5.13Q20.59 4.76 21.35 6.08L22.39 7.88Q23.1 9.17 22 10.24L21.15 11.06C20.49 11.7 20.49 12.3 21.15 12.94L22 13.76Q23.1 14.83 22.39 16.12L21.35 17.92Q20.59 19.24 19.07 18.87L18 18.61C16.76 18.31 15.51 19.04 15.15 20.25L14.87 21.2C14.55 22.29 14.19 22.87 13.11 22.87H10.89C9.81 22.87 9.45 22.29 9.13 21.2L8.85 20.25C8.49 19.04 7.24 18.31 6 18.61L4.93 18.87Q3.41 19.24 2.65 17.92L1.61 16.12Q.9 14.83 2 13.76L2.85 12.94C3.51 12.3 3.51 11.7 2.85 11.06L2 10.24Q.9 9.17 1.61 7.88L2.65 6.08Q3.41 4.76 4.93 5.13L6 5.39C7.24 5.69 8.49 4.96 8.85 3.75L9.13 2.8C9.45 1.71 9.81 1.13 10.89 1.13Z" +
        "M16.12 12C16.12 17.49 7.88 17.49 7.88 12C7.88 6.51 16.12 6.51 16.12 12Z", evenOdd = true)

    private fun symbol(name: String, outline: String = "", solid: String = "", evenOdd: Boolean = false) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            val ink = SolidColor(Color.Black)
            if (outline.isNotEmpty()) addPath(PathParser().parsePathString(outline).toNodes(),
                stroke = ink, strokeLineWidth = 1.85f, strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round)
            if (solid.isNotEmpty()) addPath(PathParser().parsePathString(solid).toNodes(), fill = ink,
                pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero)
        }.build()

    private const val BooksShape = "M2.7 6Q2.7 4.5 4.2 4.5H5.1Q6.6 4.5 6.6 6V18.5Q6.6 20 5.1 20H4.2Q2.7 20 2.7 18.5ZM9.7 4.5Q9.7 3 11.2 3H12Q13.5 3 13.5 4.5V18.5Q13.5 20 12 20H11.2Q9.7 20 9.7 18.5ZM16.6 7.2Q16.3 5.7 17.7 5.4L18.2 5.3Q19.7 5 20 6.5L22 17.8Q22.3 19.3 20.9 19.6L20.3 19.7Q18.9 20 18.6 18.5Z"
    val Books = symbol("Books", BooksShape)
    val Down = symbol("Collapse", "M5 9L12 16L19 9")
    val Back = symbol("Back", "M10 5L3 12L10 19M3 12H21")
    val Fullscreen = symbol("Focus", "M4 9V6Q4 4 6 4H9M15 4H18Q20 4 20 6V9M20 15V18Q20 20 18 20H15M9 20H6Q4 20 4 18V15")
    val Lyrics = symbol("Lyrics", "M3 6H12M3 11H10M3 16H7M17 15V4L21 6M17 15C17 19 10 20 10 16C10 13 14 12 17 13Z")
    val Album = symbol("Album", "M12 3A9 9 0 1 0 12 21A9 9 0 1 0 12 3M12 9A3 3 0 1 0 12 15A3 3 0 1 0 12 9M6 12Q6 8 10 6")
    private const val heart = "M12 20C10 18 3 14 3 8.7C3 3.5 9 2 12 6.5C15 2 21 3.5 21 8.7C21 14 14 18 12 20Z"
    val FavoriteBorder = symbol("Heart", heart)
    val FavoritePending = symbol("Heart status", heart + "M8.5 11H8.6M12 11H12.1M15.5 11H15.6")
    val Favorite = symbol("Loved", heart, heart)
    val PlayArrow = symbol("Play", solid = "M6 5.2Q6 2.7 8.2 4L20 10.7Q22 12 20 13.3L8.2 20Q6 21.3 6 18.8Z")
    val Pause = symbol("Pause", solid = "M5 5Q5 4 6 4H9Q10 4 10 5V19Q10 20 9 20H6Q5 20 5 19ZM14 5Q14 4 15 4H18Q19 4 19 5V19Q19 20 18 20H15Q14 20 14 19Z")
    val SkipNext = symbol("Next", "M19 5V19", "M5 6Q5 4 7 5L16 11Q17.5 12 16 13L7 19Q5 20 5 18Z")
    val SkipPrevious = symbol("Previous", "M5 5V19", "M19 6Q19 4 17 5L8 11Q6.5 12 8 13L17 19Q19 20 19 18Z")
    val Queue = symbol("Queue", "M3 5H21M3 12H12M3 19H12","M16 10L22 15L16 20Z")
    val Order = symbol("Order", "M3 8H21M17 4L21 8L17 12M3 17H13")
    val Shuffle = symbol("Shuffle", "M3 6C7 6 8 8 9 9M3 18C11 18 11 6 18 6H21M18 3L21 6L18 9M14 15Q16 18 19 18H21M18 15L21 18L18 21")
    private const val loop = "M3 13V10Q3 6 7 6H20M17 3L20 6L17 9M21 11V14Q21 18 17 18H4M7 15L4 18L7 21"
    val Repeat = symbol("Repeat", loop)
    val RepeatOne = symbol("RepeatOne", loop + "M10.5 11L12 9.5V14.5")
    val LibraryMusic = symbol("Library", "M3 4H11M3 9H9M3 14H6M19 15V3L11 5V17M11 17C11 21 4 22 4 18C4 15 8 14 11 15M19 15C19 19 13 19 13 16C13 13 17 12 19 13")
    val Download = symbol("Download", "M12 3V14M8 10L12 14L16 10M3 14V17Q3 21 7 21H17Q21 21 21 17V14")
    val Storage = symbol("Sources", "M3 7L12 3L21 7L12 11ZM3 12L12 16L21 12M3 17L12 21L21 17")
}

@Composable
internal fun rememberWaterTap(): Animatable<Float, AnimationVector1D> {
    val phase = remember { Animatable(1f) }
    return phase
}

internal suspend fun Animatable<Float, AnimationVector1D>.pulse() {
    snapTo(0f)
    animateTo(1f, tween(360, easing = LinearEasing))
}

internal fun Modifier.waterTap(phase: Animatable<Float, AnimationVector1D>, tint: Color): Modifier {
    return graphicsLayer {
        val t = phase.value
        val wave = kotlin.math.sin(t * 2f * Math.PI).toFloat() * (1f - t)
        scaleX = 1f - .07f * wave
        scaleY = 1f - .13f * wave
        translationY = 2.dp.toPx() * wave
    }.waterRing(phase, tint)
}

// A liquid dock already moves its icons with the lens. Keep its ripple visual only.
internal fun Modifier.waterRing(phase: Animatable<Float, AnimationVector1D>, tint: Color): Modifier =
    drawBehind {
        val t = phase.value
        if (t < 1f) drawCircle(tint.copy(alpha = .24f * (1f - t) * (1f - t)),
            radius = size.minDimension * (.18f + .30f * t), style = Stroke(1.dp.toPx()))
    }

// Read the phase in the draw pass, never recompose a list for a moving mark.
@Composable internal fun PlayingMark(playing:Boolean, tint:Color) {
    val phase=if(playing && LocalNightMotion.current.decorative)
        rememberInfiniteTransition(label="signal").animateFloat(0f, 6.2831855f,
            infiniteRepeatable(tween(1350,easing=LinearEasing)),label="wave")
    else null
    val spoken=displayLabel(if(playing)"播放中" else "当前歌曲")
    Canvas(Modifier.size(21.dp).semantics { contentDescription=spoken }) {
        val unit=size.minDimension/24f
        val t=phase?.value
        for(i in 0..4) {
            val peak=9f-2.4f*kotlin.math.abs(i-2)
            val h=if(t==null) peak*.68f else 1.2f+(peak-1.2f)*(.54f+.46f*kotlin.math.sin(t*(2+i%2)+i*1.28f))
            val x=center.x+(i-2)*4.1f*unit
            drawLine(tint,Offset(x,center.y-h*unit),Offset(x,center.y+h*unit),2.2f*unit,StrokeCap.Round)
        }
    }
}
