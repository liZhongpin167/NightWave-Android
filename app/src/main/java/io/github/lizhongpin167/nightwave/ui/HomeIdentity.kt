package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.LayoutDirection
import io.github.lizhongpin167.nightwave.data.AccountPhotos
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

@Composable internal fun rememberHomeHeader(): HomeHeader {
    val list = rememberLazyListState()
    val collapse = rememberSaveable { mutableFloatStateOf(0f) }
    val range = with(LocalDensity.current) { 108.dp.toPx() }
    return remember(list, collapse, range) { HomeHeader(list, collapse, range) }
}

// Listen only to distance actually travelled by Home. Short rows (including Spotify's
// 1dp anchor), horizontal shelves and overscroll must not snap the identity shut.
internal class HomeHeader(
    val list: LazyListState, private val collapse: MutableFloatState, private val range: Float
) : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f) {
            collapse.floatValue = if (!list.canScrollBackward) 0f else
                (collapse.floatValue - consumed.y / range).coerceIn(0f, 1f)
        }
        return Offset.Zero
    }

    private val progress get() = if (list.canScrollBackward) motionBand(collapse.floatValue, 0f, 1f) else 0f

    // Measure the full label once: scaling must not constantly rewrap a long name.
    // Report the smaller height to the parent, leaving adjacent touch targets alone.
    val identity = Modifier.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val scale = 1f - .20f * progress
        val height = (child.height * scale).roundToInt().coerceAtLeast(constraints.minHeight)
        val start = if (layoutDirection == LayoutDirection.Rtl) 1f else 0f
        layout(child.width, height) {
            child.placeWithLayer(0, 0) {
                transformOrigin = TransformOrigin(start, 0f)
                scaleX = scale
                scaleY = scale
            }
        }
    }

    val inset = Modifier.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val gap = (10.dp.toPx() - 6.dp.toPx() * progress).roundToInt()
        val height = (child.height + gap * 2).coerceAtMost(constraints.maxHeight)
        layout(child.width, height) { child.place(0, (height - child.height) / 2) }
    }

    // Feather the scrolling content, not the bar or the flying artwork above this page.
    val content = Modifier.nestedScroll(this).graphicsLayer {
        compositingStrategy = if (list.canScrollBackward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val fade = 16.dp.toPx()
        val mask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = fade)
        onDrawWithContent {
            drawContent()
            if (list.canScrollBackward) {
                val strength = if (list.firstVisibleItemIndex > 0) 1f else
                    (list.firstVisibleItemScrollOffset / fade).coerceIn(0f, 1f)
                drawRect(mask, size = Size(size.width, fade), alpha = strength, blendMode = BlendMode.DstOut)
            }
        }
    }
}

@Composable internal fun AccountPortrait(owner: String, avatar: String?, modifier: Modifier) {
    // A parent can constrain only one axis of size(); clip the inscribed square.
    val portrait = modifier.wrapContentSize().aspectRatio(1f).clip(CircleShape)
    if (owner == "kugou:native") {
        if (avatar.isNullOrBlank()) {
            Box(portrait.background(Accent.copy(alpha = .13f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Person, null, Modifier.fillMaxSize(.66f), tint = Accent)
            }
        } else ProfileAvatar(avatar, "头像", portrait)
        return
    }
    if (owner == "local") {
        ProfileAvatar(avatar.orEmpty(), "头像", portrait)
        return
    }
    val context = LocalContext.current.applicationContext
    key(owner) {
        val photo by produceState<Bitmap?>(null, owner, avatar) {
            try {
                AccountPhotos.load(context, owner, avatar) { value = it }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A missing, offline or unreadable photo does not block the account.
            }
        }
        Box(portrait.background(Accent.copy(alpha = .13f)), contentAlignment = Alignment.Center) {
            val current = photo
            if (current != null) Image(current.asImageBitmap(), displayLabel("头像"), Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Outlined.Person, null, Modifier.fillMaxSize(.66f), tint = Accent)
        }
    }
}

@Composable internal fun HomeIdentity(name: String, avatar: String?, greet: Boolean, modifier: Modifier = Modifier, owner: String, subtitle: String? = null) {
    val english = language().current == Language.EN
    val question = if (english) "What would you like to hear today?" else "今天想听点什么？"
    val greeting = if (greet) welcomeTitle("") else ""
    val line = when {
        name.isBlank() -> greeting.ifBlank { question }
        !greet -> name
        english -> "$greeting, $name"
        else -> "$name，$greeting"
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints {
            // The outer weighted row already excludes the search and device actions.
            val target = if (LocalShortWindow.current || LocalPageWidth.current < 340) 56.dp else 64.dp
            val diameter = minOf(target, maxWidth / 3, maxHeight)
            AccountPortrait(owner, avatar, Modifier.size(diameter))
        }
        BoxWithConstraints(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
            // Measure after search/device buttons take their space, including the user's display fonts.
            val measurer = rememberTextMeasurer()
            val fonts = LocalDisplayFonts.current
            val title = remember(line, fonts) { fonts.annotate(line) }
            val style = LocalTextStyle.current.copy(fontWeight = FontWeight.Bold, lineHeight = 22.sp)
            val wide = style.copy(fontSize = 18.sp)
            val compact = style.copy(fontSize = 16.sp)
            val available = constraints.maxWidth
            val fits = measurer.measure(title, wide, softWrap = false).size.width <= available
            val split = !fits && greet && name.isNotBlank() &&
                measurer.measure(title, compact, softWrap = false).size.width > available
            Column {
                if (split) {
                    Text(if (english) greeting else name, style = compact, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (english) name else greeting, style = compact, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(line, style = if (fits) wide else compact, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (subtitle != null || line != question) Text(subtitle ?: question, color = LocalContentColor.current.copy(alpha = .74f),
                    fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable internal fun AccountSummary(owner: String, name: String, avatar: String?, platform: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AccountPortrait(owner, avatar, Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name.ifBlank { platform }, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (name.isNotBlank()) Text(platform, fontSize = 14.sp, color = LocalContentColor.current.copy(alpha = .68f))
        }
    }
}
