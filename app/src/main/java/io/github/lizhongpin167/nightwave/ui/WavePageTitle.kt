package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp

@Composable internal fun RowScope.BrowserHeading(title: String, sub: Boolean,
    leading: @Composable RowScope.() -> Unit = {}, back: () -> Unit) {
    if (sub) WaveIconButton(back) { Icon(WaveIcons.Back, displayLabel("返回")) }
    leading()
    WavePageTitle(title, sub, Modifier.weight(1f).padding(start = 6.dp).heightIn(min = 48.dp))
}

/** Same title slot and transition for Orbit and the main shell. */
@Composable internal fun WavePageTitle(heading: String, sub: Boolean, modifier: Modifier = Modifier) {
    val timing = LocalNightMotion.current
    // The 48dp touch target belongs to the slot, not to the text line. Let the
    // animated child measure at its natural height so its centre matches Back.
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        AnimatedContent(heading, Modifier.fillMaxWidth().clipToBounds(), contentAlignment = Alignment.CenterStart, transitionSpec = {
            val slide = timing.transition<IntOffset>(NightMotion.PEER)
            val enter = slideInVertically(slide) { it / 2 } + fadeIn(timing.transition(NightMotion.PEER))
            val exit = slideOutVertically(slide) { -it / 2 } + fadeOut(timing.transition(135))
            ContentTransform(enter, exit, sizeTransform = null)
        }, label = "page title") { title ->
            Text(title, fontSize = if (sub || title.length > 16) 21.sp else 26.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
