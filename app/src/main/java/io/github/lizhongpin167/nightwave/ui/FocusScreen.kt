package io.github.lizhongpin167.nightwave.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal class PlayerFocus(val active: Boolean, val open: () -> Unit, val close: () -> Unit) {
    @OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
    @Composable
    fun Display(expanded: Boolean, track: Track, playing: Playing, appearance: Appearance,
                model: PlayerPort, player: @Composable () -> Unit) {
        val timing = LocalNightMotion.current
        backTransition(active, false, expanded, close).Crossfade(modifier = Modifier.fillMaxSize(),
            animationSpec = timing.transition(appearance.playerTransitionMs)) { focused ->
            if (focused) FocusScreen(track, playing, appearance, model, close) else player()
        }
    }
}

@Composable
internal fun rememberPlayerFocus(playerVisible: Boolean = true): PlayerFocus {
    var focusMode by rememberSaveable { mutableStateOf(false) }
    val hostActivity = androidx.activity.compose.LocalActivity.current
    var previousOrientation by rememberSaveable { mutableIntStateOf(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }
    var previousBars by rememberSaveable { mutableIntStateOf(3) }
    var previousBarsBehavior by rememberSaveable {
        mutableIntStateOf(androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_DEFAULT)
    }
    fun openFocus() {
        if (!playerVisible || focusMode) return
        previousOrientation = hostActivity?.requestedOrientation
            ?: android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        hostActivity?.window?.let { window ->
            val root = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
            val statusShown = root?.isVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars()) != false
            val navShown = root?.isVisible(androidx.core.view.WindowInsetsCompat.Type.navigationBars()) != false
            previousBars = (if (statusShown) 1 else 0) or (if (navShown) 2 else 0)
            previousBarsBehavior = androidx.core.view.WindowCompat
                .getInsetsController(window, window.decorView).systemBarsBehavior
        }
        focusMode = true
    }
    // A restored request is not a window owner until the player has a real track.
    // Losing that track disposes the window effect in the very same composition.
    val active = focusMode && playerVisible
    FocusWindow(active, hostActivity, previousOrientation, previousBars, previousBarsBehavior)
    return PlayerFocus(active, ::openFocus) { focusMode = false }
}

@Composable
private fun FocusWindow(
    active: Boolean, activity: Activity?, previousOrientation: Int, previousBars: Int, previousBarsBehavior: Int
) {
    DisposableEffect(active, activity, previousOrientation, previousBars, previousBarsBehavior) {
        val window = activity?.window
        if (!active || activity == null || window == null) return@DisposableEffect onDispose {}
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val wasKeptOn = window.attributes.flags and keepOn != 0
        window.addFlags(keepOn)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(status or navigation)
        if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            if (!wasKeptOn) window.clearFlags(keepOn)
            controller.systemBarsBehavior = previousBarsBehavior
            if (!activity.isChangingConfigurations) {
                if (previousBars and 1 != 0) controller.show(status) else controller.hide(status)
                if (previousBars and 2 != 0) controller.show(navigation) else controller.hide(navigation)
                activity.requestedOrientation = previousOrientation
            }
        }
    }
}

private val focusClockFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
internal fun FocusScreen(
    track: Track, playing: Playing, appearance: Appearance, model: PlayerPort, close: () -> Unit
) {
    var arrowVisible by remember { mutableStateOf(true) }
    val touch = LocalTouch.current
    var revealCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(revealCount) {
        arrowVisible = true
        delay(4_000)
        arrowVisible = false
    }

    Box(Modifier.fillMaxSize().background(Color(0xff201c3f))
        .pointerInput(Unit) { detectTapGestures { touch.play(); revealCount++ } }) {
        FlowBackground(track.cover, maxOf(appearance.blur, 18f), .45f, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Color(0xff13112b).copy(alpha = .18f), Color(0xff0d0c20).copy(alpha = .58f)
        ))))
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            BoxWithConstraints(Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 20.dp, vertical = 8.dp)) {
                val landscape = maxWidth > maxHeight
                val clockWidth = maxWidth
                val size = minOf(clockWidth * .185f, maxHeight * if (landscape) .38f else .23f)
                val clockSize = with(LocalDensity.current) { size.toSp() }
                Column(Modifier.fillMaxSize()) {
                    FocusBackButton(arrowVisible, appearance.motion, close)
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        FocusClock(clockSize)
                    }
                    if (landscape) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            FocusTrack(track, playing.remoteLabel, Modifier.weight(1f))
                            FocusControls(track, playing, model, appearance.motion)
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FocusTrack(track, playing.remoteLabel, Modifier.fillMaxWidth())
                            FocusControls(track, playing, model, appearance.motion)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusBackButton(visible: Boolean, motion: Boolean, close: () -> Unit) {
    val timing = LocalNightMotion.current
    Box(Modifier.height(48.dp)) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(timing.transition(if (motion) 160 else 0)),
            exit = fadeOut(timing.transition(if (motion) 220 else 0))
        ) {
            PlayerButton(WaveIcons.Back, "退出专注页", motion, close,
                foreground = Color.White, enabled = visible)
        }
    }
}

@Composable
private fun FocusClock(size: androidx.compose.ui.unit.TextUnit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val time by produceState(LocalTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = LocalTime.now()
                delay(1000 - System.currentTimeMillis().mod(1000L))
            }
        }
    }
    Text(time.format(focusClockFormat), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
        fontSize = size, lineHeight = size * 1.10f, maxLines = 1, softWrap = false)
}

@Composable
private fun FocusTrack(track: Track, remoteLabel: String?, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Cover(track.cover, Modifier.size(46.dp).clip(RoundedCornerShape(9.dp)))
        Column(Modifier.weight(1f)) {
            Text(track.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(remoteLabel?.let { "$it · " + track.artist } ?: track.artist,
                color = Color.White.copy(alpha = .72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FocusControls(track: Track, playing: Playing, model: PlayerPort, motion: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        PlayerStep(playing,model,motion,false,foreground=Color.White)
        PlaybackToggle(playing, model, motion, Color.White.copy(alpha = .18f), Color.White, glassInk = Color.White)
        PlayerStep(playing,model,motion,true,foreground=Color.White)
        if (!track.providerManaged) model.actions.favorite?.let { favorite ->
            PlayerButton(if (track.favorite) WaveIcons.Favorite else WaveIcons.FavoriteBorder,
                if (track.favorite) "取消收藏" else "收藏", motion, { favorite(track) }, trackKey = track.id, foreground = Color.White)
        }
    }
}
