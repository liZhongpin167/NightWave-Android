package io.github.lizhongpin167.nightwave

import androidx.core.content.edit
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.provider.*
import io.github.lizhongpin167.nightwave.orbit.OnlineHost
import io.github.lizhongpin167.nightwave.ui.*

class MainActivity : ComponentActivity() {
    private var online:MusicProvider?=null
    private var local:PlayerModel?=null

    private var shared by mutableStateOf<SharedItem?>(null)
    private fun receive(intent: Intent):Boolean {
        val link=when(intent.action){
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> return false
        }
        val item=parseSharedItem(link) ?: return false
        shared=item
        return true
    }

    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        if(!receive(intent)) {
            if(intent.action==Intent.ACTION_VIEW)online?.callback(intent)
            else if(intent.action==Intent.ACTION_SEND)unsupported()
        }
    }

    private fun unsupported(){
        android.widget.Toast.makeText(this,androidLabel(this,"请分享 Spotify 的歌曲、专辑、歌手或歌单链接"),android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(savedInstanceState==null && !receive(intent)){
            if(intent.action==Intent.ACTION_SEND)unsupported()
            if(intent.data!=null){intent.data=null;finish();return}
        }
        enableEdgeToEdge()
        val prefs=getSharedPreferences("last_page",MODE_PRIVATE)
        val saved=ListeningMode.stored(prefs.getString("listening",null))
        val existing=if(prefs.contains("dock3"))ListeningMode.LOCAL else null
        setContent {
            val appearance by (application as NightWaveApp).preferences.appearance.collectAsStateWithLifecycle(Appearance())
            var source by remember {
                mutableStateOf(MusicSource.restore(saved ?: existing, prefs.getString("provider", null)))
            }
            var picking by rememberSaveable { mutableStateOf(false) }
            // Show the new welcome tour once on upgrade; existing libraries remain mounted.
            var replay by rememberSaveable { mutableStateOf(source!=null && shared==null &&
                intent.action!=Intent.ACTION_VIEW && !prefs.getBoolean("languageTour90",false)) }
            val current=source
            var previousLibrary by remember { mutableStateOf<MusicSource?>(null) }
            val libraryDirection = if (current == null) 0 else previousLibrary?.let { switchDirection(it, current) } ?: 0
            fun selectSource(next: MusicSource, fromLibrary: Boolean) {
                val blocked = if (next != current) online?.blockedReason else null
                if (blocked != null) {
                    android.widget.Toast.makeText(this, blocked, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    if (next != shared?.source) shared = null
                    if (next != current) {
                        if (current?.usesLibraryPlayer==true && !next.usesLibraryPlayer) local?.pauseForOnline()
                        prefs.edit {
                            putString("listening", next.mode.name)
                            putString("provider", next.key)
                        }
                        previousLibrary = if (fromLibrary) current else null
                        source = next
                    }
                    picking = false
                }
            }
            val confirm: (MusicSource) -> Unit = { selectSource(it, false) }
            val timing = rememberNightMotion(appearance.motion, appearance.lightMotion)
            val arrival = remember(current) {
                androidx.compose.animation.core.Animatable(if (timing.enabled) libraryDirection.toFloat() else 0f)
            }
            // A provider can spend the first frames creating its controller. Start the
            // clock only when its library (including a sign-in page) enters composition.
            val ready = remember(arrival) { kotlinx.coroutines.CompletableDeferred<Unit>() }
            LaunchedEffect(arrival, timing) {
                if (arrival.value == 0f) return@LaunchedEffect
                if (!timing.enabled) { arrival.snapTo(0f); return@LaunchedEffect }
                ready.await()
                withFrameNanos { }
                arrival.animateTo(0f, timing.transition(NightMotion.PAGE))
            }
            val shortcuts = current?.let { selected ->
                LibraryNavigation(selected, libraryDirection, arrival.asState(), previousLibrary, { ready.complete(Unit) }) { next ->
                    if (!picking && !replay && shared == null && next != selected)
                        selectSource(next, true)
                }
            }
            CompositionLocalProvider(LocalLanguage provides rememberLanguage(), LocalModePicker provides {picking=true},
                LocalLibraryNavigation provides shortcuts) {
                val pickerVisible = picking || (current == null && shared != null)
                val pickerState = remember { MutableTransitionState(false) }
                pickerState.targetState = pickerVisible
                val picker = rememberTransition(pickerState, label = "provider picker")
                val progress = picker.animateFloat({ timing.transition(280) }, label = "provider slide") {
                    if (it) 1f else 0f
                }
                val presenting = pickerVisible || pickerState.currentState || !pickerState.isIdle
                val behind = if (presenting) Modifier.fillMaxSize().graphicsLayer {
                    val depth = progress.value
                    translationX = -size.width * .16f * depth
                    alpha = 1f - .36f * depth
                    scaleX = 1f - .04f * depth
                    scaleY = scaleX
                } else Modifier
                Box(if (replay || presenting) behind.clearAndSetSemantics {} else behind) {
                    when(current){
                        MusicSource.LOCAL, MusicSource.QQ -> key(current) {
                            val model=viewModel<PlayerModel>()
                            DisposableEffect(model) {
                                local = model
                                model.attachPlayback()
                                onDispose { local = null }
                            }
                            NightWave(model, qq=current==MusicSource.QQ)
                        }
                        MusicSource.APPLE -> {
                            io.github.lizhongpin167.nightwave.provider.apple.AppleLibrary(appearance, this@MainActivity)
                        }
                        MusicSource.SPOTIFY -> {
                            var instance by remember { mutableIntStateOf(0) }
                            val selected = requireNotNull(current)
                            key(selected, instance) {
                                val provider = remember {
                                    selected.createProvider(this@MainActivity) { instance++ }.also {
                                        if (libraryDirection != 0) it.controller.tab = 1
                                    }
                                }
                                DisposableEffect(provider) {
                                    online = provider
                                    provider.start()
                                    onDispose { online = null; provider.release() }
                                }
                                LaunchedEffect(provider, shared) {
                                    val item = shared ?: return@LaunchedEffect
                                    if (item.source == provider.source) {
                                        snapshotFlow { provider.readyForLinks }.first { it }
                                        if (shared == item && provider.open(item)) shared = null
                                    }
                                }
                                OnlineHost(provider, provider.controller, appearance)
                            }
                        }
                        null -> Unit
                    }
                }
                LaunchedEffect(shared, current) {
                    if (shared != null) {
                        replay = false
                        picking = current != shared?.source
                    }
                }
                if (current != null && !presenting && !replay && shared == null) AutomaticUpdateNotice(appearance)
                if (current != null) VoyageLayer(replay, appearance, current, close={prefs.edit { putBoolean("languageTour90",true) }; replay=false},
                    spotifyStatus = online?.account?.status?.takeIf { current == MusicSource.SPOTIFY })
                VoyageLayer(current==null && shared==null, appearance, finish={destination,nick->
                    prefs.edit {
                        putBoolean("languageTour90",true)
                        putString("nick",nick)
                        putBoolean("greet",nick.isNotEmpty())
                        if (destination.mode==ListeningMode.LOCAL && destination.server==null) putString("firstStop",destination.name)
                    }
                    confirm(destination.source)
                })
                if (presenting) {
                    // A floating dialog can start below the status bar yet measure the full
                    // display height. Share the activity window and its insets with the tour.
                    val close = { shared = null; picking = false }
                    val focus = LocalFocusManager.current
                    LaunchedEffect(Unit) { focus.clearFocus() }
                    // Keep the outgoing selection stable even after the new provider is committed.
                    val from = remember { current }
                    val requested = remember { shared?.source }
                    BackHandler(enabled = from != null) { if (pickerVisible) close() }
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() }) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            translationX = size.width * (1f - progress.value)
                        }.pageDepth(false, 1f) { 1f - progress.value }) {
                            SourceCenter(from, requested, appearance, online, close) { if (pickerVisible) confirm(it) }
                        }
                        if (!pickerVisible) Box(Modifier.fillMaxSize().pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() })
                    }
                }
            }
        }
    }
}
