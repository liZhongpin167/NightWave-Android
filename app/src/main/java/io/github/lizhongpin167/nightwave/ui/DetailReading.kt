package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// WaveFrame already subtracts the rail. Constrain the page, not AnimatedContent's
// viewport: shared artwork still needs to travel all the way from an edge card.
internal const val DETAIL_WIDTH = 800

internal fun Modifier.readingPane(tablet: Boolean): Modifier = if (!tablet) this else
    wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = DETAIL_WIDTH.dp).fillMaxWidth()

internal fun detailColumns(width: Int, tablet: Boolean, fontScale: Float): Int {
    val available = if (tablet) minOf(width, DETAIL_WIDTH) else width
    val scale = if (tablet) fontScale.coerceIn(1f, 1.3f) else 1f
    return (available / (154 * scale)).toInt().coerceIn(2, 6)
}

internal fun splitDetail(width: Float, fontScale: Float): Boolean =
    width >= 552f * fontScale.coerceAtLeast(1f)

/** Shared cover-to-detail layout. Use the actual reading pane, not the display width. */
@Composable internal fun CollectionStage(
    artwork: @Composable (Dp) -> Unit,
    details: @Composable (wide: Boolean, width: Dp) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val short = LocalShortWindow.current
        val split = splitDetail(maxWidth.value, scale) || (short && maxWidth >= 488.dp)
        val side = if (split) minOf(maxWidth * .33f, if (short) 182.dp else 246.dp)
            else minOf(maxWidth * .62f, if (short) 160.dp else 248.dp)
        val space = if (split) maxWidth - side - 24.dp else maxWidth
        if (split) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            artwork(side)
            Box(Modifier.weight(1f)) { details(true, space) }
        } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            artwork(side)
            Box(Modifier.fillMaxWidth()) { details(false, space) }
        }
    }
}

/** Use the measured inner width, including in portrait and split-screen. */
@Composable internal fun PlaylistActions(
    play: @Composable (Modifier) -> Unit, filter: @Composable (Modifier) -> Unit
) {
    @Composable fun stacked() {
        play(Modifier.fillMaxWidth().heightIn(min = 50.dp))
        Spacer(Modifier.height(10.dp))
        filter(Modifier.fillMaxWidth())
    }
    if (!LocalTablet.current) {
        stacked()
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (splitDetail(maxWidth.value, LocalDensity.current.fontScale)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                play(Modifier.weight(.36f).heightIn(min = 56.dp))
                filter(Modifier.weight(.64f))
            }
        } else Column { stacked() }
    }
}

/** One lazy item at every tablet width, so changing columns never renumbers songs. */
@Composable internal fun TabletArtistSummary(
    portrait: @Composable () -> Unit, details: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
        if (splitDetail(maxWidth.value, LocalDensity.current.fontScale)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Box(Modifier.weight(.42f).clip(waveShape(22.dp))) { portrait() }
                Column(Modifier.weight(.58f)) { details() }
            }
        } else Column(Modifier.fillMaxWidth()) {
            // ArtistHero has a 1.24 aspect ratio and a 360 dp height limit.
            Box(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 444.dp)
                .fillMaxWidth().clip(waveShape(22.dp))) { portrait() }
            details()
        }
    }
}
