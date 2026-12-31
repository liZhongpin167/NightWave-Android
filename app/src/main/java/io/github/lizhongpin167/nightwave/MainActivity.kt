package io.github.lizhongpin167.nightwave

import androidx.core.content.edit
import android.content.Intent
import android.os.Bundle
import com.musicone.source.kugou.Kg19Directory
import androidx.lifecycle.lifecycleScope
import io.github.lizhongpin167.nightwave.sync.MigrationJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import io.github.lizhongpin167.nightwave.unified.*
import io.github.lizhongpin167.nightwave.orbit.Vault

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        // A trial smoke launch must not restart an interrupted scan. Unlike the
        // directory diagnostic, leave normal account and playback controls alone.
        // Opening the migration page explicitly still loads its local checkpoint.
        val deferRestore = BuildConfig.FORMAL_TRIAL &&
            intent?.getBooleanExtra("nw.kg22.deferAutoRestore", false) == true
        if (!directoryCheck && !deferRestore) (application as NightWaveApp).migrationState.restoreOnce()
    }

    private var online:SpotifyProvider?=null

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
        if (BuildConfig.FORMAL_TRIAL) this.intent?.removeExtra("nw.kg22.deferAutoRestore")
        if(!receive(intent)) {
            if(intent.action==Intent.ACTION_VIEW)online?.callback(intent)
            else if(intent.action==Intent.ACTION_SEND)unsupported()
        }
    }

    private fun unsupported(){
        android.widget.Toast.makeText(this,androidLabel(this,"请分享 Spotify 的歌曲、专辑、歌手或歌单链接"),android.widget.Toast.LENGTH_SHORT).show()
    }

    private val directoryCheck: Boolean
        get() = BuildConfig.FORMAL_TRIAL && intent?.getBooleanExtra("nw.kg19.directoryCheck", false) == true

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        Kg19Directory.diagnostics = directoryCheck
        if (directoryCheck) lifecycleScope.launch(Dispatchers.IO) {
            val summary = runCatching {
                val saved = MigrationJournal(java.io.File(noBackupFilesDir, "migration16")).inspect()
                if (saved == null) "none" else "paused=" + saved.paused +
                    " matched=" + saved.rows.size + " total=" + (saved.source?.size ?: 0) +
                    " writing=" + saved.writing
            }.getOrDefault("unreadable")
            Kg19Directory.note("directory checkpoint=$summary")
        }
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
            val handoff = (application as NightWaveApp).playbackHandoff
            val dockDevice by handoff.dockDevice.collectAsStateWithLifecycle()
            val unifiedStarted = remember { hasRunningMixedQueue() }
            val unified = if (unifiedStarted) rememberUnifiedQueue(
                viewModel<PlayerModel>(), spotify = { online }
            ) else null
            val keepUnified = unified?.active == true
            val canUseSpotify = remember(keepUnified, current) {
                keepUnified && Vault(this@MainActivity).let { it.has && it.enabled }
            }
            var previousLibrary by remember { mutableStateOf<MusicSource?>(null) }
            var startShares by remember { mutableStateOf(emptyMap<MusicSource, Float>()) }
            val libraryDirection = if (current == null) 0 else previousLibrary?.let { switchDirection(it, current) } ?: 0
            fun selectSource(next: MusicSource, fromLibrary: Boolean, shares: Map<MusicSource, Float> = emptyMap()) {
                if (!next.selectable) return
                val blocked = if (current == MusicSource.SPOTIFY && next != current) online?.blockedReason else null
                if (blocked != null) {
                    android.widget.Toast.makeText(this, blocked, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    if (next != shared?.source) shared = null
                    if (next != current) {
                        if (current == MusicSource.SPOTIFY) {
                            online?.controller?.state?.value?.let { now ->
                                handoff.carrySpotify(now.device?.id, now.playing && now.standbyLabel == null)
                            }
                        }
                        prefs.edit {
                            putString("listening", next.mode.name)
                            putString("provider", next.key)
                        }
                        previousLibrary = if (fromLibrary) current else null
                        startShares = shares
                        // A live SDK renderer can outlast its page. Reset browsing, not playback,
                        // before composing the new header and tab clocks.
                        if (fromLibrary && next == MusicSource.SPOTIFY) online?.controller?.selectTab(1)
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
                arrival.animateTo(0f, timing.transition(NightMotion.PEER))
            }
            val shortcuts = current?.let { selected ->
                LibraryNavigation(selected, libraryDirection, arrival.asState(), previousLibrary, { ready.complete(Unit) }, startShares) { next ->
                    if (!picking && !replay && shared == null && source == selected && next != selected) {
                        val interrupted = if (arrival.value == 0f) emptyMap() else MusicSource.available.associateWith {
                            sourceShare(it == selected, it == previousLibrary, arrival.value, startShares[it])
                        }
                        selectSource(next, true, interrupted)
                    }
                }
            }
            CompositionLocalProvider(LocalLanguage provides rememberLanguage(), LocalModePicker provides {picking=true},
                LocalLibraryNavigation provides shortcuts,
                LocalMixedQueue provides unified?.takeIf { it.active && it.current != null }) {
                val pickerVisible = picking || (current == null && shared != null)
                val progress = remember { Animatable(0f) }
                var edge by remember { mutableFloatStateOf(1f) }
                LaunchedEffect(pickerVisible, timing) {
                    if (pickerVisible) edge = 1f
                    val target = if (pickerVisible) 1f else 0f
                    val remaining = kotlin.math.abs(target - progress.value)
                    progress.animateTo(target, timing.transition((280 * remaining).toInt()))
                }
                val moving by remember { derivedStateOf { progress.value > 0f } }
                val presenting = pickerVisible || moving
                val behind = if (presenting) Modifier.fillMaxSize().graphicsLayer {
                    translationX = -size.width * .18f * edge * progress.value
                }.drawWithContent {
                    drawContent()
                    drawRect(Color.Black, alpha = predictiveParentShade(progress.value))
                } else Modifier
                Box(if (replay || presenting) behind.clearAndSetSemantics {} else behind) {
                    // The SDK renders audio in this WebView, not in the Spotify page.
                    // Keep the same renderer (including a paused queue) across library visits.
                    var instance by remember { mutableIntStateOf(0) }
                    val spotify = if (current == MusicSource.SPOTIFY || canUseSpotify ||
                        online?.controller?.keepRenderer == true || dockDevice != null && online != null) key(instance) {
                        val provider = remember {
                            MusicSource.SPOTIFY.createProvider(this@MainActivity) { instance++ }.also {
                                if (libraryDirection != 0) it.controller.tab = 1
                            }
                        }
                        DisposableEffect(provider) {
                            online = provider
                            provider.start()
                            onDispose { online = null; provider.release() }
                        }
                        AndroidView({ provider.controller.host }, Modifier.size(1.dp))
                        provider
                    } else null
                    when(current){
                        MusicSource.LOCAL, MusicSource.QQ, MusicSource.KUGOU -> key(current) {
                            val model=viewModel<PlayerModel>()
                            NightWave(model, qq=current==MusicSource.QQ, kugou=current==MusicSource.KUGOU,
                                spotify=spotify?.controller)
                        }
                        MusicSource.APPLE -> {
                            io.github.lizhongpin167.nightwave.provider.apple.AppleLibrary(appearance, this@MainActivity)
                        }
                        MusicSource.SPOTIFY -> {
                            val provider = requireNotNull(spotify)
                            key(provider) {
                                DisposableEffect(provider) {
                                    provider.controller.browsing = true
                                    onDispose { provider.controller.browsing = false }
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
                    // Register after the provider: gestures must never pop a hidden playlist.
                    // The same clock drives open, rewind and the remaining distance on release.
                    BackHandler(enabled = from != null && !pickerVisible) {}
                    CompositionLocalProvider(
                        LocalNightMotion provides timing,
                        LocalPredictiveBack provides (appearance.predictiveBack && android.os.Build.VERSION.SDK_INT >= 34),
                        LocalTouch provides rememberTouchFeedback(appearance.touchFeedback)
                    ) {
                        NightBackHandler(from != null && pickerVisible,
                            seek = { fraction, sign ->
                                edge = sign
                                progress.snapTo(1f - fraction)
                            },
                            restore = {
                                progress.animateTo(1f, timing.transition(NightMotion.GLASS_OUT))
                                edge = 1f
                            }, onBack = close)
                    }
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() }) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            translationX = size.width * edge * (1f - progress.value)
                        }) {
                            SourceCenter(from, requested, appearance, online.takeIf { from == MusicSource.SPOTIFY }, close) {
                                if (pickerVisible) confirm(it)
                            }
                        }
                        if (!pickerVisible) Box(Modifier.fillMaxSize().pointerInput(Unit) { kotlinx.coroutines.awaitCancellation() })
                    }
                }
            }
        }
    }
}
