package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.MusicSource

internal class LibraryNavigation(
    val current: MusicSource, val direction: Int, val arrival: State<Float>,
    val previous: MusicSource? = null, val ready: () -> Unit = {},
    val switch: (MusicSource) -> Unit
)
internal val LocalLibraryNavigation = compositionLocalOf<LibraryNavigation?> { null }

// One live player/controller at a time. Never crossfade two provider trees.
internal fun switchDirection(from: MusicSource, to: MusicSource) =
    MusicSource.available.indexOf(to).compareTo(MusicSource.available.indexOf(from))

// Transfer the spare width between exactly two chips. The picker stays anchored.
internal fun sourceShare(active: Boolean, previous: Boolean, offset: Float): Float {
    val remaining = kotlin.math.abs(offset).coerceIn(0f, 1f)
    return when {
        active -> 1f - remaining
        previous -> remaining
        else -> 0f
    }
}

@Composable internal fun Modifier.libraryArrival(library: Boolean): Modifier {
    val nav = LocalLibraryNavigation.current
    if (!library || nav == null || nav.direction == 0) return this
    LaunchedEffect(nav.arrival) { nav.ready() }
    val light = LocalNightMotion.current.light
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer {
        val offset = nav.arrival.value
        translationX = minOf(size.width * .16f, (if (light) 12.dp else 72.dp).toPx()) * offset * if (rtl) -1f else 1f
        alpha = 1f - (if (light) .38f else .88f) * kotlin.math.abs(offset)
    }
}

// Local filters keep the same library and account. Move only the changing content,
// never the scroll state, and do not replay this motion when a row re-enters view.
@Composable internal fun Modifier.scopeArrival(scope: String, animateFirst: Boolean = false): Modifier {
    val timing = LocalNightMotion.current
    val seen = remember { mutableStateOf<String?>(if (animateFirst) null else scope) }
    val reveal = remember(scope) {
        androidx.compose.animation.core.Animatable(if (seen.value == scope || !timing.enabled) 1f else 0f)
    }
    LaunchedEffect(reveal, timing) {
        seen.value = scope
        if (!timing.enabled) reveal.snapTo(1f)
        else if (reveal.value < 1f) reveal.animateTo(1f, timing.transition(NightMotion.MENU))
    }
    return graphicsLayer {
        val remaining = 1f - reveal.value
        alpha = 1f - .48f * remaining
        translationY = if (timing.light) 0f else 12.dp.toPx() * remaining
    }
}

@Composable internal fun LibrarySwitcher(
    rows: List<Source> = emptyList(), tracks: List<Track> = emptyList(),
    scope: String = "", choose: (String) -> Unit = {}
) {
    val nav = LocalLibraryNavigation.current ?: return
    val platforms = MusicSource.available
    val picker = LocalModePicker.current
    // A carousel hid the preceding service on 360dp screens. Reserve one touch
    // target for every platform; the active name has first claim on spare space.
    Column(Modifier.fillMaxWidth().testTag("library-switcher"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = if (maxWidth < 400.dp) 6.dp else 8.dp
            val room = maxWidth - (48.dp + gap) * platforms.size
            val compact = maxWidth < 56.dp + 150.dp * platforms.size
            val full = ((maxWidth - 48.dp - gap * platforms.size) / platforms.size).coerceAtMost(178.dp)
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("library-sources"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                platforms.forEach { platform ->
                    val active = nav.current == platform
                    val share = sourceShare(active, nav.previous == platform, nav.arrival.value)
                    val threshold = 48.dp + 46.dp * fontScale
                    val width = when {
                        !compact -> full
                        room < threshold -> 48.dp
                        else -> 48.dp + (room.coerceAtMost(204.dp) - 48.dp) * share
                    }
                    val mini = compact && width < threshold
                    SourceChip(active, displayLabel(platform.title), null, {
                        if (!active) nav.switch(platform)
                    }, modifier = Modifier.width(width).testTag("platform-" + platform.key), iconOnly = mini,
                        selection = share) {
                        Image(painterResource(platform.cover), null, Modifier.size(24.dp))
                    }
                }
                SourceChip(false, word(R.string.switch_provider), null, picker,
                    modifier = Modifier.width(48.dp).testTag("platform-picker"), iconOnly = true, picker = true) {
                    Icon(Icons.Outlined.SwapHoriz, null, tint = MaterialTheme.colorScheme.primary)
                }

            }
        }
        // A library filter must never switch accounts or displace the platform buttons.
        if (nav.current == MusicSource.LOCAL && rows.size > 1) ScopeStrip(rows, tracks, scope, choose)
    }
}
