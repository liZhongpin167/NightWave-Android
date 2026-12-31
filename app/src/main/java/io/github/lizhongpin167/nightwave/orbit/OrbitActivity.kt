package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.sync.recording
import io.github.lizhongpin167.nightwave.sync.Platform as LikePlatform
import androidx.core.content.edit
import android.content.Intent
import androidx.core.net.toUri
import android.os.SystemClock
import io.github.lizhongpin167.nightwave.playback.SpotifyListeningArt
import io.github.lizhongpin167.nightwave.playback.TodayListening
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.Lifecycle
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.ui.Block
import io.github.lizhongpin167.nightwave.ui.PlayerActions
import io.github.lizhongpin167.nightwave.ui.PlayerPort
import io.github.lizhongpin167.nightwave.ui.Playing
import io.github.lizhongpin167.nightwave.ui.QueueOwner
import io.github.lizhongpin167.nightwave.ui.PlaybackDevice
import io.github.lizhongpin167.nightwave.unified.UnifiedSpotifyTurn
import io.github.lizhongpin167.nightwave.unified.UnifiedStatus
import kotlin.coroutines.cancellation.CancellationException

private const val WAITING_FOR_PLAYER = "暂未收到设备的播放状态，请检查播放设备"

internal enum class SpotifyAccountState { RESTORING, SETUP, CONNECTED }

internal class OrbitController(val activity:ComponentActivity, private val restart:()->Unit): PlayerPort {
    private val listeningOwner = Any()
    override val position = MutableStateFlow(0L)
    override val state = MutableStateFlow(Playing())
    override val actions = PlayerActions(source = "Spotify", lyrics = true,
        devices = ::showDevices, remoteQueue = ::showConnectQueue,
        origin = { item ->
            val from = track?.takeIf { it.row.uri==item.id }?.let { sourceRow(it.context,it.row,lists?.rows.orEmpty()) }
            from?.let { source ->
                val row=originDetails?.takeIf { it.uri==source.uri } ?: source
                io.github.lizhongpin167.nightwave.ui.PlayerOrigin(row.title) { openFromPlayer(row) }
            }
        },
        album = { item ->
            val current = track?.row?.takeIf { it.uri==item.id } ?: saved?.rows?.find { it.uri==item.id }
            albumFor(current ?: Row(item.title,item.artist,item.id,item.cover,album=item.album))
        },
        artist = { item ->
            if (item.artist.isNotBlank()) openFromPlayer(Row(item.artist,"歌手",item.id), fromSong = true)
        },
        favorite = { item ->
            val row=latest?.row?.takeIf{it.uri==item.id}
                ?: saved?.rows?.find{it.uri==item.id}
                ?: Row(item.title,item.artist,item.id,item.cover,item.duration.toInt(),item.album)
            saveItem(row,!item.favorite)
        },
        mode = { if (state.value.capabilities.canChangeMode) showOrder = true })
    override fun toggle() {
        val shown = state.value
        if (!shown.capabilities.canToggle) return
        if (shown.standbyLabel != null) {
            if (!local) { showDevices(); return }
            val rows = saved?.rows ?: return
            rows.firstOrNull { it.uri == shown.id }?.let { start(it, rows) }
        } else if (shown.remoteLabel != null) controlRemote(if (shown.playing) "pause" else "play")
        else control(if (track?.playing == true) "pause" else "play")
    }
    override fun previous() = userControl("previous")
    override fun next() = userControl("next")
    override fun seek(value:Long) = userControl("seek",value.toInt())

    private fun userControl(op: String, ms: Int = 0) {
        val caps = state.value.capabilities
        if (op == "seek" && !caps.canSeek || op == "next" && !caps.canNext || op == "previous" && !caps.canPrevious) return
        if (state.value.remoteLabel != null) controlRemote(op, ms) else control(op, ms)
    }

    internal var queue by mutableStateOf(OrbitQueue(emptyList()))
        private set

    internal var searching by mutableStateOf(false)
    internal var catalog by mutableStateOf(true)
    internal val explore=Catalog { session }
    internal val trail=OrbitTrail { expanded = state.value.metadata != null }
    internal var librarySection by mutableStateOf(false)
    internal var history by mutableStateOf<List<String>>(emptyList())
    internal fun saveTerms(terms:List<String>){history=terms;vault.terms=terms}
    internal var albumGroups by mutableStateOf(false)
    internal fun library(section:CollectionTab,fromSongs:Boolean=false){
        albumGroups=fromSongs
        tab=1;libraryTab=section;librarySection=true;search="";filterLibrary=false
    }
    internal fun pushList(title:String){trail.push(Row(title,"",null))}
    internal fun push(item:Row, artKey:String?=null) {
        if(item.uri!=null)trail.push(item,artKey)
    }
    private fun openFromPlayer(item: Row, fromSong: Boolean = false) {
        if (!expanded || (!fromSong && item.uri == null)) return
        trail.push(item, fromSong = fromSong, fromPlayer = true)
        expanded = false
    }
    internal fun artistFor(uri:String?,name:String) {
        if(name.isBlank())return
        trail.push(Row(name,"歌手",uri),fromSong=true)
    }
    internal var followRevision by mutableIntStateOf(0)
    internal fun changeFollow(row:Row,want:Boolean) {
        val uri=row.uri?:return
        if(FOLLOW_WRITE !in permissions || FOLLOW_READ !in permissions){
            login(setOf(FOLLOW_READ,FOLLOW_WRITE));return
        }
        work(Lane.FOLLOW) { s->
            val result=withContext(Dispatchers.IO){syncSaved(uri,want){path,verb->s.call(path,verb)}}
            rememberMembership(uri,result)
            vault.libraryKey?.let { key -> withContext(Dispatchers.IO) { vault.cache.invalidate("following",key) } }
            followRevision++
            status=if(result!=want)"关注状态待确认" else if(result)"已关注" else "已取消关注"
        }
    }
    private val scope=MainScope()
    private val syncLikes get() = (activity.application as NightWaveApp).likeSync
    private val playbackHandoff get() = (activity.application as NightWaveApp).playbackHandoff
    private var unbindPlayback: (() -> Unit)? = null
    internal var browsing by mutableStateOf(false)
    internal var unifiedTurn by mutableStateOf<UnifiedSpotifyTurn?>(null)
        private set
    internal var dockVisible by mutableStateOf(false)
    private val watchingPlayer get() = browsing || dockVisible || unifiedTurn?.active == true
    private val confirmingRemote get() = unifiedTurn?.let {
        it.needsConnectConfirmation(local, track) && vault.enabled && it.owner == vault.libraryKey
    } == true
    internal val keepRenderer get() = local && (track != null || confirmation?.isActive == true)
    private val visible get()=activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    private val consent by lazy { activity.getSharedPreferences("spotify_media",android.content.Context.MODE_PRIVATE) }
    internal var deviceName by mutableStateOf(playerName(consent.getString("connect_name",null).orEmpty()) ?: ENGINE_NAME)
        private set
    internal var renaming by mutableStateOf(false)
        private set
    internal var renameFailed by mutableStateOf(false)
        private set

    internal fun renameDevice(value:String) {
        val name=playerName(value) ?: return
        val player=sdk ?: return
        if (renaming || mine.isBlank() || playerBusy || name==deviceName) return
        renaming=true
        renameFailed=false
        player.rename(name) { ok ->
            renaming=false
            renameFailed=!ok
            if (ok) {
                deviceName=name
                consent.edit { putString("connect_name",name) }
                if(local) {
                    output=output?.copy(name=name)
                    val old=state.value
                    state.value=old.copy(device=old.device?.copy(name=name))
                }
                devices=devices.map { if(it.id==mine) it.copy(name=name) else it }
            }
        }
    }

    internal var rememberMedia by mutableStateOf(false)
        private set
    internal fun setMediaConsent(allow:Boolean){
        rememberMedia=allow
        consent.edit { putBoolean("sdk.scdn.co",allow) }
    }
    internal fun forgetMedia(){
        if(accountBusy || (local && track?.playing==true))return
        setMediaConsent(false)
        playbackHandoff.cancelSpotify()
        if(local){LocalMedia.update(null);activity.stopService(service);output=null;update(null)}
        sdk?.close();sdk=null;mine="";devices=emptyList()
        engine="已取消记住，下次连接时询问"
    }
    private val vault by lazy{Vault(activity.applicationContext)}
    internal val host by lazy{FrameLayout(activity)}
    private var session:Session?=null
    private var sdk:WebProbe?=null
    private var request:Login?=null
    private var owner:Job?=null

    private val pendingPause=PendingLocalPause()
    private var pauseCheck:Job?=null
    private var lastRemote=0L
    private fun pollView(): PollView = when {
        track == null -> PollView.EMPTY
        track?.playing != true -> PollView.PAUSED
        expanded || unifiedTurn?.active == true -> PollView.PLAYER
        searching || detail != null || librarySection || trail.current != null -> PollView.BROWSE
        tab == 2 -> PollView.SETTINGS
        tab == 1 -> PollView.BROWSE
        else -> PollView.HOME
    }
    internal suspend fun yieldToPlayer() {
        if (playerBusy || devicesBusy) snapshotFlow { !playerBusy && !devicesBusy }.first { it }
    }
    private var lastState=0L
    internal val unifiedSampleAge get() = SystemClock.elapsedRealtime() - lastState
    internal var client by mutableStateOf("")
        private set
    internal var hasGrant by mutableStateOf(false)
        private set
    internal val enabled get() = vault.enabled
    internal fun mixedOwner(): String? = if (vault.enabled && session != null) vault.libraryKey else null
    internal val canStopProvider get() = !accountBusy && !pending && !(local && track?.playing==true)

    internal val canConfigure get() = !connected && !accountBusy && !pending && !hasGrant

    internal fun saveClient(value:String) {
        if (!canConfigure || vault.has || !validClientId(value)) return
        vault.configureClient(value)
        client=value
        status=""
    }

    internal fun setProviderEnabled(value:Boolean) {
        if (!canStopProvider || !vault.has || value == vault.enabled) return
        vault.enabled=value
        // Dispose the complete owner, SDK view, timers and transient navigation.
        // The encrypted account and its shelf stay intact until explicit sign-out.
        restart()
    }
    // The first composition precedes connect(). A pending restore is not a signed-out account.
    internal var accountState by mutableStateOf(SpotifyAccountState.RESTORING)
        private set
    internal val connected get() = accountState == SpotifyAccountState.CONNECTED
    internal var pending by mutableStateOf(false)
    private val tasks = OrbitWork()
    private var signingIn by mutableStateOf(false)
    internal val busy get() = signingIn || Lane.ACCOUNT in tasks
    internal val accountBusy get() = signingIn || tasks.any
    internal val playerBusy get() = tasks.playing
    internal val devicesBusy get() = tasks.devices
    internal val saveBusy get() = Lane.SAVE in tasks
    internal val followBusy get() = Lane.FOLLOW in tasks
    internal var status by mutableStateOf("")
    internal var engine by mutableStateOf("")
    internal var pins by mutableStateOf<List<String>?>(null)
        private set
    internal fun pinPlaylists(ids:List<String>?) {
        vault.pins=ids
        pins=ids
    }
    internal val portraitOwner get() = vault.portraitOwner
    internal var profileImage by mutableStateOf<String?>(null)
    internal var originDetails by mutableStateOf<Row?>(null)
    internal var accountId by mutableStateOf<String?>(null)
        private set
    internal var profile by mutableStateOf("")
    internal var mine by mutableStateOf("")
    internal var output by mutableStateOf<Output?>(null)
    internal var devices by mutableStateOf<List<Output>>(emptyList())
    internal var source by mutableStateOf<Now?>(null)
    // Position is high-frequency. Keep it off the home/playlist composition path.
    private var latest:Now?=null
    internal var track by mutableStateOf<Now?>(null)
        private set
    private var lastLocalTrack: String? = null
    private var shelf by mutableStateOf<Shelf?>(null)
    private var savedIndex by mutableStateOf<SavedIndex?>(null)
    internal val savedIds get() = savedIndex?.ids.orEmpty()
    private fun publishSaved(value: Shelf?, time: Long) {
        savedIndex = value?.let { SavedIndex(it, time) }
        shelf = value
        if (track == null) state.value = standbyState()
    }
    internal var saved: Shelf?
        get() = shelf
        set(value) = publishSaved(value,System.currentTimeMillis())

    private fun standbyState() = standby(saved?.rows.orEmpty(), lastLocalTrack)
    internal var lists by mutableStateOf<Shelf?>(null)
    private var listsChecked=0L
    private var savedFull=0L
    private val playlistReads=SharedReads<PlaylistRead>()
    internal var detail by mutableStateOf<Shelf?>(null)
    internal var detailTitle by mutableStateOf("")
    internal var loading by mutableStateOf("")
    internal var expanded by mutableStateOf(false)
    internal var deviceSheet by mutableStateOf(false)
    internal var tab by mutableIntStateOf(0)
    internal fun selectTab(value: Int) {
        trail.clear()
        librarySection = false
        tab = value
        search = ""
        detail = null
        detailSource = null
        detailArt = null
        searching = false
        filterLibrary = false
    }
    internal var search by mutableStateOf("")
    internal val local get()=output?.id==mine && mine.isNotBlank()
    internal val ready get()=output!=null && !playerBusy
    private val service get()=Intent(activity,PlaybackService::class.java)

    fun connect(){
        scope.launch {
            syncLikes.api.spotifyChanged.collect { (key, row, liked) ->
                if (key == vault.libraryKey && session != null) {
                    val uri = row.uri ?: return@collect
                    changes++
                    if (liked == null) {
                        membership.remove(uri)
                        checkedAt.remove(uri)
                        savedIndex = saved?.let { SavedIndex(it, 0L) }
                    } else {
                        rememberMembership(uri, liked)
                        publishSaved(saved?.withSaved(row, liked), savedIndex?.time ?: System.currentTimeMillis())
                    }
                    withContext(Dispatchers.IO) { vault.cache.invalidate("saved", key) }
                }
            }
        }
        unbindPlayback = playbackHandoff.bindSpotify {
            if (local && track?.playing == true) {
                // A late start may be a different song than the pause already in flight.
                pauseCheck?.cancel()
                control("pause")
            }
        }
        rememberMedia=consent.getBoolean("sdk.scdn.co",false)
        client=vault.id
        hasGrant=vault.has
        if(hasGrant && enabled) authorize {Session(vault.id,vault,vault.restore()).apply{refresh()}}
        else accountState = SpotifyAccountState.SETUP
    }
    fun release(){unbindPlayback?.invoke();unbindPlayback=null;scope.cancel();detach()}
    private fun detach(){
        unifiedTurn?.cancel(UnifiedStatus.REPLACED)
        unifiedTurn = null
        TodayListening.get(activity).stop(listeningOwner)
        originDetails=null;accountId=null;connectInfo=null;connectSong=null;filterLibrary=false;albumLoading=false;albumOffset=0;moreAlbums=false
        pendingPause.clear()
        pauseCheck?.cancel()
        cancelConfirmation()
        owner?.cancel();owner=null;profileJob=null
        sdk?.close();sdk=null
        LocalMedia.dispatch=null;LocalMedia.update(null);activity.stopService(service)
        mine="";output=null;track=null;latest=null;devices=emptyList();source=null
        showOrder=false;pendingOrder=null
        discardQueue();state.value=Playing();position.value=0L;expanded=false
        historyReads.clear();playlistReads.clear();listsChecked=0L;savedFull=0L;lastRemote=0L
        searching=false;explore.clear();history=emptyList();trail.clear();librarySection=false
    }
    internal fun logout(){
        if(accountBusy)return
        playbackHandoff.cancelSpotify()
        detach()
        setMediaConsent(false)
        session?.close()?:vault.clear()
        syncLikes.clear(LikePlatform.SPOTIFY)
        hasGrant=false
        permissions=emptySet();membership.clear();checkedAt.clear();detailSource=null;detailArt=null;moreSong=null;moreSongOrigin=null;askSaving=false;libraryTab=CollectionTab.LISTS
        personal=false;artistPeriod=Period.SHORT;artistCache.clear();feeds.clear();fetched.clear();feedError="";sections=emptySet();request=null;pending=false
        session=null;lastLocalTrack=null;accountState=SpotifyAccountState.SETUP;pins=null;profileImage=null;profile="";saved=null;lists=null;detail=null;loading=""
        status="";engine="";tab=0;expanded=false;search="";deviceSheet=false
    }
    internal suspend fun <T> playlistTask(action: (Session) -> T): T {
        val active = session ?: throw Expired()
        val result = withContext(Dispatchers.IO) { action(active) }
        if (session !== active) throw CancellationException()
        return result
    }
    internal var filterLibrary by mutableStateOf(false)
    internal var moreAlbums by mutableStateOf(false)
    internal var albumLoading by mutableStateOf(false)
    private var albumOffset=0
    internal fun fetchAlbums(more:Boolean=false,force:Boolean=false) {
        if(albumLoading || !more && !force && feeds[Block.ALBUMS]!=null) return
        val s=session?:return
        val job=owner?:return
        CoroutineScope(job+Dispatchers.Main.immediate).launch {
            albumLoading=true
            val offset=if(more)albumOffset else 0
            try {
                if (!more && !force) readCached("albums")?.let {
                    feeds[Block.ALBUMS]=it.shelf.rows
                    albumOffset=it.nextOffset
                    moreAlbums=it.hasMore
                    if(it.fresh(System.currentTimeMillis())) return@launch
                }
                yieldToPlayer()
                val (count,hasNext,result)=withContext(Dispatchers.IO) {
                    val data=s.call("/me/albums?limit=50&offset=$offset")
                    val rows=parseFeed(Block.ALBUMS,data)
                    Triple(data.getAsJsonArray("items").size(), !data.str("next").isNullOrEmpty(), rows)
                }
                val prior=if(more)feeds[Block.ALBUMS].orEmpty() else emptyList()
                feeds[Block.ALBUMS]=(prior+result).distinctBy{it.uri}
                fetched[Block.ALBUMS]=SystemClock.elapsedRealtime()
                albumOffset=offset+count
                moreAlbums=count>0 && hasNext
                if(!more) storeShelf("albums",Shelf(result,1,result.size),albumOffset,moreAlbums)
            }catch(e:Exception) {
                if(e is CancellationException)throw e
                if (feeds[Block.ALBUMS]==null && e !is HttpError) status="专辑暂时不可用 · "+reason(e)
                if (e !is HttpError || e.status!=429) moreAlbums=true
            }finally{albumLoading=false}
        }
    }
    internal fun albumFor(song:Row, origin:String?=null) {
        val fromPlayer=expanded
        fun visitAlbum(item:Row) {
            if(item.uri==null || expanded!=fromPlayer)return
            if (fromPlayer) openFromPlayer(item) else push(item, origin)
        }
        if(song.albumUri.kind()=="album"){
            visitAlbum(Row(song.album?:"专辑",song.subtitle,song.albumUri,song.image))
            return
        }
        val id=song.uri?.substringAfterLast(':')?:return
        if(!id.matches(Regex("[a-zA-Z0-9]{22}"))) return
        val visit=trail.revision
        work(Lane.BROWSE) {s->
            val item=withContext(Dispatchers.IO) {
                val album=s.call("/tracks/$id").obj("album")?:throw Incomplete()
                val cover = song.image?.takeIf { origin != null && it.isNotBlank() } ?: album.art()
                Row(album.str("name")?:song.album.orEmpty(),song.subtitle,album.str("uri"),cover)
            }
            if(trail.revision==visit)visitAlbum(item)
        }
    }

    internal var detailSource by mutableStateOf<Row?>(null)
    internal var detailArt by mutableStateOf<OrbitPlaylistArt?>(null)
    internal var libraryTab by mutableStateOf(CollectionTab.LISTS)
    internal var artistPeriod by mutableStateOf(Period.SHORT)
    internal var permissions by mutableStateOf(emptySet<String>())
        private set
    internal val canEditLists get() = permissions.containsAll(LIST_SCOPES)
    internal val canUpload get() = IMAGE_SCOPE in permissions && canEditLists
    internal fun requestEditing(cover:Boolean=false) {
        login(if(cover) LIST_SCOPES+IMAGE_SCOPE else LIST_SCOPES)
    }
    internal var moreSongOrigin:String?=null
    internal var moreSong by mutableStateOf<Row?>(null)
    internal var askSaving by mutableStateOf(false)
    internal val membership=mutableStateMapOf<String,Boolean>()
    private val checkedAt=mutableMapOf<String,Long>()
    private fun rememberMembership(uri:String,value:Boolean) {
        membership[uri]=value
        checkedAt[uri]=System.currentTimeMillis()
    }
    private fun recentlyChecked(uri:String,now:Long):Boolean =
        checkedAt[uri]?.let { now-it in 0 until RECENT_MS } == true ||
            savedIndex?.answer(uri,now)!=null
    private var saving by mutableStateOf<String?>(null)
    private var changes=0
    internal fun showSongs(name:String, rows:List<Row>) {
        search="";detailSource=null;detailArt=null;detailTitle=name
        detail=Shelf(rows,1,rows.size)
    }

    internal suspend fun readVisibleLikes(uris:List<String>) {
        yieldToPlayer()
        val now=System.currentTimeMillis()
        val ids=uris.distinct().filterNot { recentlyChecked(it,now) }
        if(ids.isEmpty() || "user-library-read" !in permissions)return
        val serial=changes
        val result=memberships(ids,explore.get(containsPath(ids),fresh=true))
        if(serial==changes && saving==null)result.forEach { (uri,value)->rememberMembership(uri,value) }
    }

    internal suspend fun checkSaved(uri:String) {
        val s=session ?: return
        if(uri.kind()==null)return
        val serial=changes
        try {
            delay(400)
            yieldToPlayer()
            if (recentlyChecked(uri,System.currentTimeMillis())) return
            val found=withContext(Dispatchers.IO){checkMembership(s.call(libraryPath(uri,true)))}
            if(s===session && serial==changes && saving!=uri) rememberMembership(uri,found)
        } catch(e:Exception) {
            if(e is CancellationException) throw e
            stage("membership "+reason(e))
        }
    }

    internal suspend fun storeShelf(name:String, rows:Shelf?, offset:Int=0, more:Boolean=false,
        time:Long=System.currentTimeMillis(),snapshot:String?=null,cursor:String?=null) {
        val entry=CachedShelf(vault.libraryKey ?: return,time,rows ?: return,offset,more,snapshot,
            if (name=="saved") savedFull else 0L,cursor)
        val stored=withContext(Dispatchers.IO){ vault.cache.put(name,entry) }
        if (!stored && status.isBlank()) status="曲库已载入，但未能保存到本机"
    }

    private val historyReads=SharedReads<HistoryPage>()
    internal suspend fun readHistory(before:Long?, prior:HistoryPage?=null):HistoryPage {
        val s=session ?: throw Expired()
        val path=Block.HISTORY.feed(permissions) ?: throw Expired()
        return historyReads.get(before?.toString() ?: "head") {
            val disk=readCached("feed_HISTORY")
            val existing=disk?.timeline()
            yieldToPlayer()
            val page=historyPage(explore.get(path+(before?.let{"&before="+it} ?: ""),fresh=true),before)
            val result=mergeHistory(if(before==null) existing else prior,page,before)
            if(s!==session)throw CancellationException()
            if(before==null || (existing!=null && existing==prior && before==existing.before)) {
                // Loading older pages does not extend freshness of the newest page.
                val time=if(before==null) System.currentTimeMillis() else disk?.time ?: 0L
                if(before==null) {
                    feeds[Block.HISTORY]=result.homeRows()
                    fetched[Block.HISTORY]=SystemClock.elapsedRealtime()
                }
                if(result.events.size<=250 || before==null) {
                    val bounded=if(result.events.size<=250) result else page
                    val rows=bounded.cacheRows()
                    storeShelf("feed_HISTORY",Shelf(rows,1,rows.size),time=time,cursor=bounded.before?.toString())
                }
            }
            result
        }
    }

    internal suspend fun readCached(name:String):CachedShelf? {
        val key=vault.libraryKey ?: return null
        return withContext(Dispatchers.IO){vault.cache.read(name,key,System.currentTimeMillis())}
    }

    internal fun saveItem(row:Row, keep:Boolean) {
        val uri=row.uri?:return
        val playlist=uri.kind()=="playlist"
        if(playlist) {
            if(accountId==null || row.ownerId==null || row.ownerId==accountId)return
            if("playlist-modify-public" !in permissions){login(setOf("playlist-modify-public"));return}
        } else if(SAVE_SCOPE !in permissions){ askSaving=true;return }
        if(busy || saving!=null || loading.isNotEmpty()) { status="正在更新，请稍后再试";return }
        val tap = syncLikes.capture(LikePlatform.SPOTIFY)
        work(Lane.SAVE) { s ->
            saving=uri
            changes++
            try {
                val originKey = vault.libraryKey
                var submitted = false
                var acknowledged = false
                val actual = syncLikes.lanes.getValue(LikePlatform.SPOTIFY).withLock {
                    if (session !== s || originKey == null || originKey != vault.libraryKey) return@work
                    if (keep && uri.kind() == "track") {
                        syncLikes.beforeSave(LikePlatform.SPOTIFY, originKey, uri, row.recording())
                        if (session !== s || originKey != vault.libraryKey) return@work
                    }
                    withContext(Dispatchers.IO) {
                        syncSaved(uri, keep) { path, verb ->
                            check(originKey == vault.libraryKey)
                            if (verb == "PUT" || verb == "DELETE") submitted = true
                            s.call(path, verb).also { if (verb == "PUT") acknowledged = true }
                        }
                    }
                }
                if (session !== s || originKey != vault.libraryKey) return@work
                if (actual == keep && submitted && uri.kind() == "track") {
                    if (keep) syncLikes.added(LikePlatform.SPOTIFY, originKey, row.recording(), uri,
                        reversible = acknowledged, tap = tap)
                    else syncLikes.removed(LikePlatform.SPOTIFY, originKey, row.recording(), uri, tap = tap)
                }
                rememberMembership(uri,actual)
                if(playlist){
                    refreshLists()
                } else if(uri.startsWith("spotify:track:")) {
                    // A local edit does not revalidate hundreds of other songs.
                    val time=savedIndex?.time ?: System.currentTimeMillis()
                    publishSaved(saved?.withSaved(row,actual),time)
                    storeShelf("saved",saved,time=time)
                } else {
                    vault.libraryKey?.let { key ->
                        withContext(Dispatchers.IO) { vault.cache.invalidate("albums",key) }
                    }
                    if(feeds[Block.ALBUMS]==null) fetchAlbums()
                    val albums=feeds[Block.ALBUMS].orEmpty()
                    feeds[Block.ALBUMS]=Shelf(albums,1,albums.size).withSaved(row,actual).rows
                    fetched.remove(Block.ALBUMS)
                }
                status=when {
                    actual!=keep -> "Spotify 暂未同步，请稍后刷新"
                    actual -> "已收藏到 Spotify"
                    else -> "已取消 Spotify 收藏"
                }
            } finally {
                saving=null
                changes++
            }
        }
    }

    internal suspend fun loadOrigin(uri:String) {
        if(uri.kind() !in listOf("artist","playlist") || lists?.rows?.any{it.uri==uri}==true)return
        try {
            delay(250)
            yieldToPlayer()
            val row=explore.resolve(sharedRow(uri))
            if(track?.context==uri)originDetails=row
        }catch(e:Exception){ if(e is CancellationException)throw e }
    }

    internal fun retryPlaylistInfo(item:Row) {
        work(Lane.BROWSE) { s->
            val resolved=explore.resolve(item)
            if(accountId==null)accountId=withContext(Dispatchers.IO){s.call("/me").str("id")}
            if(detailSource?.uri==item.uri)detailSource=resolved
            if(accountId==null || resolved.ownerId==null)status="无法确认歌单归属，暂不修改收藏"
        }
    }

    internal fun refreshLists() {
        val s=session?:return
        val parent=owner?:return
        CoroutineScope(parent+Dispatchers.Main.immediate).launch {
            try {
                lists=readLibrary(s,"lists")
                listsChecked=System.currentTimeMillis()
                storeShelf("lists",lists)
            } catch(e:Exception) {
                if(e is CancellationException)throw e
                status="歌单暂未刷新 · "+reason(e)
            }
        }
    }
    internal var personal by mutableStateOf(false)
        private set
    internal val feeds = mutableStateMapOf<Block, List<Row>>()
    private val artistCache = mutableMapOf<Period,Pair<Long,List<Row>>>()
    private val fetched = mutableMapOf<Block, Long>()
    private var profileJob: Job? = null
    private fun loadProfile(s: Session, force: Boolean) {
        val parent = owner ?: return
        if (profileJob?.isActive == true) return
        profileJob = CoroutineScope(parent + Dispatchers.Main.immediate).launch {
            fun show(row: Row) {
                accountId = row.ownerId
                profileImage = row.image
                profile = row.subtitle
                io.github.lizhongpin167.nightwave.data.AccountPhotos.warm(activity, portraitOwner, row.image)
            }
            try {
                if (!force) readCached("profile")?.let { cached ->
                    val row = cached.shelf.rows.singleOrNull()
                    if (row?.ownerId != null) {
                        show(row)
                        if (cached.fresh(System.currentTimeMillis())) return@launch
                    }
                }
                if (!force) delay(800)
                yieldToPlayer()
                val user = withContext(Dispatchers.IO) { s.call("/me") }
                val id = user.str("id")?.takeIf { it.isNotBlank() } ?: return@launch
                // Retain just the fields the account view and playlist ownership need.
                val row = Row("Spotify", user.str("display_name").orEmpty(), null, user.art(), ownerId=id)
                show(row)
                storeShelf("profile",Shelf(listOf(row),1,1))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // A missing avatar must not hide a previously loaded library.
            }
        }
    }

    private var feedJob: Job? = null
    internal var feedError by mutableStateOf("")
    private var sections = emptySet<Block>()
    private var loadingPeriod=Period.SHORT
    private var loadingPermissions=emptySet<String>()

    internal fun loadHome(enabled: Set<Block>, force: Boolean = false) {
        val sameContext = artistPeriod==loadingPeriod && permissions==loadingPermissions
        if (!force && sameContext && enabled==sections && feedJob?.isActive==true) return
        sections = enabled
        loadingPeriod=artistPeriod
        loadingPermissions=permissions
        val s = session ?: return
        val scopes = s.auth.scopes.split(' ').toSet()
        val parent = owner ?: return
        val previous=feedJob
        if (force || !sameContext) previous?.cancel()
        feedJob = CoroutineScope(parent + Dispatchers.Main.immediate).launch {
            if (sameContext && !force) previous?.join()
            if (enabled!=sections) return@launch
            feedError = ""
            val period = artistPeriod
            val pendingSections=mutableMapOf<Block,Pair<String,String>>()
            for (section in enabled) {
                if(section==Block.ALBUMS) {
                    fetchAlbums(force=force)
                    continue
                }
                val path = section.feed(scopes,period) ?: continue
                val ttl = section.freshFor()
                val name=if (section==Block.ARTISTS) "artists_"+period.code else "feed_"+section.name
                if (!force && feeds[section]==null) readCached(name)?.let { cached ->
                    if (section==Block.ARTISTS && period!=artistPeriod) return@launch
                    feeds[section]=if(section==Block.HISTORY) cached.timeline()?.homeRows() ?: cached.shelf.rows
                        else cached.shelf.rows
                    val age=System.currentTimeMillis()-cached.time
                    if (age in 0 until ttl) {
                        val timestamp=SystemClock.elapsedRealtime()-age
                        fetched[section]=timestamp
                        if(section==Block.ARTISTS) artistCache[period]=timestamp to cached.shelf.rows
                    }
                }
                val last=fetched[section]
                if (!force && last!=null && SystemClock.elapsedRealtime()-last < ttl) continue
                pendingSections[section]=name to path
            }
            val retries = ReadBudget()
            for ((section,request) in pendingSections) {
                if(enabled!=sections || period!=artistPeriod) return@launch
                val (name,path)=request
                try {
                    // Only space actual network misses, not reads from the local cache.
                    delay(350)
                    yieldToPlayer()
                    if(section==Block.HISTORY) {
                        readHistory(null)
                        continue
                    }
                    val data = retries.read({ delay(it) }) {
                        withContext(Dispatchers.IO) { parseFeed(section, s.call(path)) }
                    }
                    if (section==Block.ARTISTS && period!=artistPeriod) return@launch
                    feeds[section] = data
                    fetched[section] = SystemClock.elapsedRealtime()
                    if(section==Block.ARTISTS) artistCache[period]=SystemClock.elapsedRealtime() to data
                    storeShelf(name,Shelf(data,1,data.size))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (e is HttpError && e.status==429) {
                        feedError=reason(e)
                        // Still load other sections from disk. Session.call enforces the deadline.
                    } else if (e is Expired) break
                    else if (feedError.isBlank()) feedError=section.title+" · "+reason(e)
                }
            }
        }
    }
    internal fun selectPeriod(value:Period){
        if(artistPeriod==value) return
        artistPeriod=value
        val cached=artistCache[value]
        if(cached==null) {
            fetched.remove(Block.ARTISTS)
            feeds.remove(Block.ARTISTS)
        } else {
            fetched[Block.ARTISTS]=cached.first
            feeds[Block.ARTISTS]=cached.second
        }
        loadHome(sections)
    }

    internal fun openAlbum(item:Row)=push(item)
    internal fun login(extra:Set<String> = emptySet()){
        if(pending){request=null;pending=false;return}
        if (!enabled || busy) return
        val id=client
        if(!validClientId(id)){status="请填写 Spotify 应用的 Client ID";return}
        val flow=Login(id,streamRequested=true,extra=(permissions+extra).intersect(EDIT_SCOPES))
        request=flow;pending=true;status=""
        runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,flow.authorize().toUri()).addCategory(Intent.CATEGORY_BROWSABLE))}
            .onFailure{request=null;pending=false;status="找不到浏览器"}
    }
    fun callback(intent:Intent){
        val i=intent
        val uri=i.dataString?:return
        i.data=null
        val flow=request?:return
        val code=try{flow.accept(uri)}catch(e:CallbackIssue){status=e.message.orEmpty();return}
        pending=false;request=null
        if(code==null){status="已取消授权";return}
        if (connected) {
            work(Lane.ACCOUNT) { s ->
                val same = withContext(Dispatchers.IO) { s.upgrade(flow.exchange(code)) }
                if (!same) { status="请选择当前登录的 Spotify 账号";return@work }
                permissions=s.auth.scopes.split(" ").toSet();personal=s.auth.personal
                status=if(permissions.containsAll(flow.extra)) "授权已更新" else "未授予所需权限"
            }
        } else authorize {Session(flow.id,vault,flow.exchange(code)).apply{persist()}}
    }
    private fun authorize(get:()->Session){
        signingIn=true;status="正在连接 Spotify…"
        scope.launch {
            try {
                val s=withContext(Dispatchers.IO){get()}
                check(s.auth.web && s.auth.streaming)
                session=s;vault.libraryKey?.let { syncLikes.api.attach(it,s) };permissions=s.auth.scopes.split(" ").toSet();personal=s.auth.personal;lastLocalTrack=vault.lastLocalTrack
                accountState=SpotifyAccountState.CONNECTED;status=""
                val job=SupervisorJob(scope.coroutineContext.job)
                owner=job
                val scope=CoroutineScope(job+Dispatchers.Main.immediate)
                startEngine(s)
                history=vault.terms;pins=vault.pins
                reload(automatic=true)
                scope.launch { observePlayback(s) }
            } catch (e:Exception) {
                if (e is CancellationException) throw e
                status="登录失败 · "+reason(e)
            } finally {
                if (accountState == SpotifyAccountState.RESTORING) accountState = SpotifyAccountState.SETUP
                hasGrant=vault.has; signingIn=false
            }
        }
    }

    // The SDK owns local time. Connect is authoritative for other renderers,
    // regardless of whether the user picked one or it was discovered on startup.
    private suspend fun observePlayback(s: Session) = coroutineScope {
        launch {
            combine(activity.lifecycle.currentStateFlow, snapshotFlow {
                if (local) track?.playing?.let { it to watchingPlayer } else null
            }) { lifecycle, sample ->
                sample?.let { (playing, shown) -> samplePeriod(true, shown && lifecycle.isAtLeast(Lifecycle.State.STARTED), playing) }
            }.distinctUntilChanged().collectLatest { period ->
                if (period == null) return@collectLatest
                while (isActive) {
                    delay(period)
                    if (local && !playerBusy) sdk?.control("sample")
                }
            }
        }
        combine(activity.lifecycle.currentStateFlow, snapshotFlow {
            val idle = watchingPlayer && connected && (!local || track?.playing != true)
            idle to (idle && confirmingRemote)
        }) { lifecycle, (eligible, remote) ->
            when {
                !eligible -> null
                lifecycle.isAtLeast(Lifecycle.State.STARTED) -> false
                remote && lifecycle.isAtLeast(Lifecycle.State.CREATED) -> true
                else -> null
            }
        }.distinctUntilChanged().collectLatest { background ->
                if (background == null) return@collectLatest
                var failures = 0
                // On returning to the foreground, recheck Connect without waiting a full idle period.
                var resumed = true
                while (isActive) {
                    if (background && !confirmingRemote) return@collectLatest
                    val view = pollView()
                    val end = latest?.takeIf { it.playing && it.row.duration > 0 }?.let {
                        lastState + (it.row.duration - it.pos).coerceAtLeast(0)
                    }
                    val now = SystemClock.elapsedRealtime()
                    val wait = if (resumed || failures != 0) lastRemote + 4200 - now
                        else nextPoll(if (background) PollView.HOME else view,lastRemote,now,end)
                    if (wait > 0) {
                        withTimeoutOrNull(wait) { snapshotFlow { pollView() }.first { it != view } }
                        continue
                    }
                    if (playerBusy || (!background && deviceSheet) || devicesBusy) { delay(1200); continue }
                    resumed = false
                    lastRemote = SystemClock.elapsedRealtime()
                    val observed = latest
                    val dest = output
                    try {
                        val data = withContext(Dispatchers.IO) { s.call("/me/player") }
                        if (observed !== latest || output != dest || playerBusy || !connected) continue
                        failures = 0
                        acceptConnect(data)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (e is HttpError && e.status == 429) {
                            delay(1000L * (e.retry ?: 30).coerceAtLeast(1))
                            failures++
                            continue
                        }
                        // Keep the last confirmed item over brief outages, never play it locally as a fallback.
                        failures++
                        delay(if (failures == 1) 4500L else 15000L)
                    }
                }
            }
    }

    private fun acceptConnect(data: com.google.gson.JsonObject) {
        val active = activeOutput(data)
        val item = active?.let { now(data) }?.takeIf { !it.row.uri.isNullOrBlank() }
        if (item == null) {
            if (!local && track != null) {
                if (data.obj("device") != null && active?.id != track?.phone)
                    unifiedTurn?.cancel(UnifiedStatus.REPLACED)
                output = mine.takeIf { it.isNotBlank() }?.let { Output(it, deviceName, "Computer", false) }
                update(null)
            }
            return
        }
        if (item.phone == mine) {
            output = Output(mine, deviceName, "Computer", true)
            update(item)
        } else {
            if (local) stopLocal()
            output = active
            update(item, data)
        }
    }

    private fun stopLocal() {
        playbackHandoff.cancelSpotify()
        TodayListening.get(activity).stop(listeningOwner)
        pendingPause.clear()
        pauseCheck?.cancel()
        LocalMedia.update(null)
        activity.stopService(service)
    }

    private fun controlRemote(op: String, ms: Int = 0) {
        val shown = state.value
        val target = latest ?: return
        val uri = target.row.uri ?: return
        if (local || shown.id != uri || shown.device?.id != target.phone || shown.remoteLabel == null) return
        val allowed = when (op) {
            "play", "pause" -> shown.capabilities.canToggle
            "seek" -> shown.capabilities.canSeek
            "previous" -> shown.capabilities.canPrevious
            "next" -> shown.capabilities.canNext
            else -> false
        }
        if (!allowed) return
        unifiedTurn?.controlIntent(op)
        if (op == "pause") pauseGeneration++
        val generation = pauseGeneration
        val mixed = unifiedTurn?.takeIf { it.matches(target) && (it.active || it.cancelled && op == "pause") }
        work(if (op == "pause") Lane.PAUSE else Lane.PLAYBACK) { s ->
            val transport = Transport(s, target.phone, preview = true)
            try {
                withContext(Dispatchers.IO) {
                    transport.command(op,uri,ms, beforeWrite = mixed?.let { turn -> {
                        if (!vault.enabled || vault.libraryKey != turn.owner ||
                            !turn.matches(transport.lastRead?.let(::now))) throw Moved()
                    } }) { _, _ -> }
                }
            } finally {
                if (session === s && latest === target && connected && (op == "pause" || generation == pauseGeneration)) {
                    transport.lastRead?.let(::acceptConnect)
                }
            }
        }
    }

    private fun startEngine(s:Session){
        val player=WebProbe(this,host,s,{id->
            val wasLocal=local
            mine=id.orEmpty()
            if (id != null && output?.id == id && !wasLocal) {
                latest?.let { update(it) }
                sdk?.control("sample")
            } else if(wasLocal || (output==null && id!=null)){
                output=id?.let{Output(it,deviceName,"Computer",false)}
                if(id==null) {
                    playbackHandoff.cancelSpotify()
                    update(null)
                }
            }
            if(id!=null){
                if(status.startsWith("W") || status=="SDK 控制失败" || status=="播放器连接中，请稍后点歌")status=""
                stage("verified NightWave")
            }
        },{n,_->
            if(local && n?.phone.let{it==null || it==mine}){
                if (n == null && track == null) return@WebProbe
                if(pendingPause.take(n,SystemClock.elapsedRealtime())){
                    stage("pause race: same local track")
                    sdk?.control("pause")
                }else update(n)
            }
        }){info->
            engine=info
            if(info.startsWith("W") || info.contains("失败") || info.contains("阻止"))status=info
        }
        sdk=player
        LocalMedia.dispatch={ op,ms ->
            stage("media $op")
            if (local && !io.github.lizhongpin167.nightwave.unified.routeMixedSpotify(this@OrbitController, op))
                control(op,ms)
        }
        try{player.start()}catch(_:Exception){engine="WebView 未启动"}
    }
    internal fun reconnect(){
        val s=session?:return
        if(accountBusy || local && track?.playing==true)return
        playbackHandoff.cancelSpotify()
        sdk?.close();if (local) { output=null;update(null) };mine="";status=""
        engine="正在连接本机播放器…"
        startEngine(s)
    }
    private fun discardQueue() {
        if (queue.rows.isNotEmpty()) queue = OrbitQueue(emptyList())
        pendingOrder = null
        reframe = false
        nextRefillAt = 0L
    }

    private fun update(incoming: Now?, remote: com.google.gson.JsonObject? = null, confirmed: OrbitQueue? = null) {
        val n = incoming?.withLibraryArt(track, queue.rows, detail?.rows, saved?.rows)
        val previous = latest
        val dest = output
        if (n != null && (n.phone != dest?.id || !local && remote == null)) return
        if (n == null || !local || n.context!=null) {
            discardQueue()
            if (n == null || previous?.phone != n.phone) showOrder = false
        }
        else if (confirmed != null) {
            reframe = false
            nextRefillAt = 0L
            queue = confirmed.observe(null, n)
        }
        else if (queue.rows.isNotEmpty()) queue = queue.observe(previous, n)
        unifiedTurn?.takeIf { it.active }?.let {
            it.observe(previous, previous?.let(::estimate) ?: 0L, n)
            it.protectTail(scope, this, n)
        }
        lastState = SystemClock.elapsedRealtime()
        latest = n
        position.value = n?.pos?.toLong() ?: 0L
        val stable = n?.copy(pos = 0)
        if (stable == null || stable.playing || stable.shuffle || stable.phone != pendingOrder?.phone ||
            stable.row.uri != pendingOrder?.row?.uri) pendingOrder = null
        if (track != stable) track = stable
        state.value = when {
            n == null || dest == null -> standbyState()
            !local -> previewState(n, dest.name, remote.takeIf { session?.auth?.web == true })
            else -> localSnapshot(n)
        }
        // Publish track first so a rejected late start pauses that song, not its predecessor.
        // Never give the clock to a Connect preview or a superseded SDK acknowledgement.
        val listening = TodayListening.get(activity)
        if (local && n?.playing == true && playbackHandoff.spotifyPlaying(n.phone, n.row.uri, n.original)) {
            val id = n.original ?: n.row.uri
            val source = vault.portraitOwner.ifBlank { "spotify" }
            val art = n.row.image?.takeIf { it.isNotBlank() && source != "spotify" }
                ?.let { SpotifyListeningArt(source, it) }
            listening.update(listeningOwner, source, id.orEmpty(), n.row.title, n.row.subtitle, true, art)
            if (!id.isNullOrBlank() && id != lastLocalTrack) {
                lastLocalTrack = id
                vault.lastLocalTrack = id
            }
            refillIfNeeded(n)
        } else listening.stop(listeningOwner)
        if (local || LocalMedia.current != null) LocalMedia.update(n?.takeIf { local }, state.value)
    }

    private fun localSnapshot(n: Now): Playing {
        val cursor = queue.cursor(n)
        return n.snapshot(cursor).copy(
            device = PlaybackDevice(n.phone, deviceName, false),
            queueOwner = when {
                cursor.valid -> QueueOwner.NIGHTWAVE
                n.context!=null -> QueueOwner.PROVIDER
                else -> QueueOwner.REMOTE_DEVICE
            }
        )
    }

    internal fun tick(){
        val n=latest?:return
        if(n.playing)position.value=estimate(n)
    }
    private fun estimate(n:Now):Long =
        (n.pos+(if(n.playing) SystemClock.elapsedRealtime()-lastState else 0L)).coerceIn(0L,n.row.duration.coerceAtLeast(0).toLong())
    private fun work(lane: Lane, localStart: Pair<String, String?>? = null, block: suspend (Session) -> Unit) {
        val s = session ?: return
        if (!tasks.acquire(lane)) {
            if (lane != Lane.PAUSE) status = "正在处理上一项操作，请稍后再试"
            return
        }
        if (lane == Lane.PLAYBACK || lane == Lane.TRANSFER || lane == Lane.PAUSE) cancelConfirmation()
        // Reserve the user's turn before the first network wait, including transfers and queue resumes.
        val claim = localStart?.let { (device, uri) -> playbackHandoff.requestSpotify(device, uri) }
        status = ""
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try{block(s)}
            catch(e:Exception){
                // A lost response can still be followed by a genuine SDK start.
                if (claim != null && !retryable(e)) playbackHandoff.rejectSpotify(claim)
                if(e is CancellationException)throw e
                status=when(e){
                    is Moved->"播放位置已变化，请刷新设备"
                    is Offline->"设备已离线，请重新选择"
                    else->reason(e)
                }
                if(deviceSheet && (lane == Lane.DEVICES || lane == Lane.TRANSFER)){
                    if(e is Offline || e is HttpError && e.status==404){
                        devices=emptyList()
                        status="设备已离线，请打开目标设备的 Spotify 再刷新"
                    }
                    if(e is Moved)status="接力状态已变化，请刷新确认"
                }
                if (e is HttpError && e.status == 429 && (!e.quota || lane == Lane.PLAYBACK))
                    nextRefillAt = SystemClock.elapsedRealtime() + 1000L * (e.retry ?: 30).coerceAtLeast(1)
                stage("command "+e.javaClass.simpleName+" "+reason(e))
            } finally { tasks.finish(lane) }
        }
    }
    // A failed page resumes at its own offset. No replay of writes, no restart of pages 1..N.
    private suspend fun readLibrary(s:Session, list:String, previous:CachedShelf?=null): Shelf {
        val budget=ReadBudget()
        val path=when(list) {
            "saved" -> "/me/tracks"
            "lists" -> "/me/playlists"
            else -> {
                require(list.matches(Regex("[A-Za-z0-9]{22}")))
                "/playlists/$list/items"
            }
        }
        val type=if(list=="lists") Library.LISTS else Library.SAVED
        suspend fun page(offset:Int):Page {
            if (offset>0) delay(280)
            return budget.read({ delay(it) }) {
                yieldToPlayer()
                withContext(Dispatchers.IO) {
                    parsePage(type,s.call("$path?limit=$LIMIT&offset=$offset"))
                }
            }
        }
        if(list!="saved")return collectPages { page(it) }
        val (result,full)=syncFavourites(previous,System.currentTimeMillis()) { offset ->
            val batch=page(offset)
            if(s===session && saved==null)
                loading="正在读取收藏  "+(offset+batch.rows.size)+" / "+batch.total
            batch
        }
        savedFull=full
        return result
    }

    internal suspend fun invalidatePlaylist(item: Row) {
        val id=item.spotifyId("playlist")
        playlistReads.cancel(id)
        listsChecked=0L
        explore.invalidatePlaylist(id)
        val key=vault.libraryKey ?: return
        withContext(Dispatchers.IO) {
            vault.cache.invalidate("playlist_"+id,key)
            vault.cache.invalidate("lists",key)
        }
    }

    internal suspend fun playlistContents(item: Row, onNetwork: () -> Unit = {}): PlaylistRead {
        val id=item.spotifyId("playlist")
        val s=session ?: throw Expired()
        return playlistReads.get(id) {
            val name="playlist_"+id
            val cached=readCached(name)
            val now=System.currentTimeMillis()
            val known=if(cached!=null && listsChecked>cached.time && now-listsChecked in 0 until RECENT_MS)
                lists?.rows?.firstOrNull { it.uri==item.uri }?.snapshot else null
            syncPlaylist(cached,now,known,version={
                onNetwork()
                yieldToPlayer()
                withContext(Dispatchers.IO) { s.call("/playlists/$id?fields=snapshot_id").str("snapshot_id") }
            },pages={ readLibrary(s,id) },save={ rows,version ->
                currentCoroutineContext().ensureActive()
                if(session!==s) throw CancellationException()
                storeShelf(name,rows,snapshot=version)
            })
        }
    }

    // One foreground retry for a rate-limited library. A fresh 429 from that
    // attempt must not start an endless refresh loop. Logout cancels the owner.
    private var libraryRetry:Job?=null
    private fun retryAfterLimit(s:Session,error:HttpError) {
        val parent=owner ?: return
        libraryRetry?.cancel()
        libraryRetry=CoroutineScope(parent+Dispatchers.Main.immediate).launch {
            delay(1000L*(error.retry ?: 30).coerceAtLeast(1)+750L)
            activity.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
            snapshotFlow { loading.isEmpty() && saving==null }.first { it }
            if(s!==session)return@launch
            if(status.contains("可重试"))status=""
            reload(automatic=true,recovery=true)
            loadHome(sections)
        }
    }

    internal fun reload(automatic:Boolean=false,recovery:Boolean=false){
        val s=session?:return
        if (vault.libraryKey==null) return
        if(loading.isNotEmpty() || saving!=null)return
        if(!recovery)libraryRetry?.cancel()
        loadProfile(s,force=!automatic)
        if(!automatic)loadHome(sections,true)
        CoroutineScope((owner?:return)+Dispatchers.Main.immediate).launch {
            loading="正在读取曲库"
            try {
                val serial = changes
                val libraryOwner = vault.libraryKey ?: return@launch
                fun stale() = s !== session || vault.libraryKey != libraryOwner || serial != changes
                // Read both snapshots before doing any I/O against Spotify.
                val pinned=if(automatic) readCached("lists") else null
                val liked=if(automatic) readCached("saved") else null
                if (stale()) return@launch
                pinned?.let { lists=it.shelf;listsChecked=it.time }
                liked?.let {
                    savedFull=it.lastFull.takeIf { stamp -> stamp>0 } ?: it.time
                    publishSaved(it.shelf,it.time)
                }
                var failure:java.io.IOException?=null
                for ((name,cached) in listOf("lists" to pinned,"saved" to liked)) {
                    val now=System.currentTimeMillis()
                    if (cached?.fresh(now)==true && (name!="saved" || now-savedFull in 0 until FULL_SYNC_MS)) continue
                    try {
                        val next=readLibrary(s,name,cached)
                        if (stale()) return@launch
                        if(name=="lists") {
                            lists=next
                            listsChecked=System.currentTimeMillis()
                        } else {
                            saved=next
                            membership.clear()
                            checkedAt.clear()
                        }
                        storeShelf(name,next)
                        if (stale()) return@launch
                    } catch(e:java.io.IOException) {
                        if (stale()) return@launch
                        if(e is Expired) throw e
                        if(failure==null || e is HttpError && e.status==429) failure=e
                    }
                }
                if (failure!=null) throw failure
                if(!automatic)status="曲库已更新"
            }catch(e:Exception){
                if(e is CancellationException)throw e
                if(e is Expired){saved=null;lists=null;detail=null}
                if(e is HttpError && e.status==429) {
                    status=reason(e)
                    if(!recovery)retryAfterLimit(s,e)
                } else status=if(saved==null)reason(e) else "暂时无法更新，已保留上次的曲库"
            }finally{if(s===session)loading=""}
        }
    }
    internal fun playlist(item:Row, origin:String? = null){
        if(item.uri.kind()!="playlist")return
        // Only top-level library playlists use the editable hub detail pane.
        if(trail.current!=null || (item.ownerId!=null && accountId!=null && item.ownerId!=accountId)){
            push(item, origin)
            return
        }
        val visit=trail.revision
        work(Lane.BROWSE) {
            val opening="正在打开歌单…"
            val page=try {
                playlistContents(item) { if (trail.revision==visit) status=opening }
            } catch(e:HttpError) {
                if(e.status!=403 && e.status!=404) throw e
                if(status==opening)status=""
                if(trail.revision==visit)push(item, origin)
                return@work
            }
            val resolved=if(item.ownerId==null)try { explore.resolve(item) }
                catch(e:Exception){if(e is CancellationException)throw e;item} else item
            if(trail.revision!=visit){
                if(status==opening)status=""
                return@work
            }
            detailArt=resolved.playlistArt(origin, item)
            detailSource=resolved;detail=page.shelf;detailTitle=item.title;search="";searching=false
            status=if(page.fallback) "暂时无法更新，显示上次的歌单" else ""
            stage("playlist tracks="+page.shelf.total)
        }
    }
    private fun ensureService(){
        if(visible && LocalMedia.service==null)runCatching{activity.startForegroundService(service)}
            .onFailure{status="未能启动后台播放"}
    }
    internal fun start(item: Row, rows: List<Row>, orderMode: Order? = null,
                       index: Int = rows.indexOfFirst { it === item }.takeIf { it >= 0 } ?: rows.indexOf(item),
                       contextUri:String? = null) {
        val uri = item.uri ?: return
        if (rows.getOrNull(index)?.uri != uri) return
        if (!ready) {
            status = when {
                playerBusy -> "正在确认上一条播放指令"
                sdk?.verificationIssue != null || engine.startsWith("W") -> "本机未连接，请选择播放设备"
                else -> "播放器连接中，请稍后点歌"
            }
            if (!playerBusy) showDevices()
            return
        }
        val native = sourceStart(contextUri,rows,index,orderMode == Order.RANDOM)
        if(native!=null) {
            sendStart(OrbitQueue(emptyList()), orderMode=orderMode, source=native)
            return
        }
        val proposal = OrbitQueue(rows, index)
        sendStart(if (orderMode == Order.RANDOM) proposal.shuffled() else proposal, orderMode = orderMode)
    }

    internal suspend fun awaitUnifiedStart() {
        yieldToPlayer()
        // A previous occurrence of this URI may have just signalled SDK pause
        // while the delayed Connect verification is still on its way.
        pauseCheck?.cancelAndJoin()
        pendingPause.clear()
    }

    internal suspend fun discoverUnifiedOutput() {
        // The provider can be mounted without opening its library. Discover an active
        // Connect renderer, but never override a newly connected local SDK or transfer.
        if (output != null || playerBusy) return
        val live = try {
            playlistTask { it.call("/me/player") }
        } catch (e: java.io.IOException) {
            if (e is Expired) throw e
            // A Connect read can fail while the SDK is still connecting locally.
            return
        }
        if (output == null && !playerBusy && connected) acceptConnect(live)
    }

    internal fun startUnified(item: Row, turn: UnifiedSpotifyTurn) {
        if (!ready || output?.id != turn.device || item.uri != turn.uri || !connected) {
            turn.cancel(UnifiedStatus.FAILED)
            return
        }
        sendStart(OrbitQueue(listOf(item)), mixed = turn)
    }

    internal fun abortUnified(turn: UnifiedSpotifyTurn) {
        val started = turn.status == UnifiedStatus.PLAYING
        val replaced = turn.status == UnifiedStatus.REPLACED
        turn.cancel(UnifiedStatus.FAILED)
        if (unifiedTurn !== turn || replaced) return
        if (local && mine == turn.device) playbackHandoff.supersedeSpotify()
        if (started && turn.matches(track) && track?.playing == true) {
            toggle()
        } else if (!local && turn.attempted) {
            // No local handoff callback exists for a lost Connect response. Probe
            // only this abandoned occurrence. A later selection cancels ownership.
            val s = session ?: return
            val generation = pauseGeneration
            fun current() = session === s && unifiedTurn === turn && !local && output?.id == turn.device &&
                generation == pauseGeneration && vault.enabled && vault.libraryKey == turn.owner
            scope.launch {
                for (wait in listOf(900L, 3_500L)) {
                    delay(wait)
                    if (!current()) return@launch
                    try {
                        val live = withContext(Dispatchers.IO) { s.call("/me/player") }
                        if (!current()) return@launch
                        val item = now(live)
                        if (turn.matches(item) && item?.playing == true &&
                            remoteAllowed(live, turn.device, "pause")) {
                            acceptConnect(live)
                            controlRemote("pause")
                            return@launch
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (!retryable(e)) return@launch
                    }
                }
            }
        }
    }

    // A proposed order is not the live queue until the renderer confirms the requested item.
    private fun sendStart(proposal: OrbitQueue, guard: String? = null, orderMode: Order? = null,
                          source:SourceStart? = null, mixed: UnifiedSpotifyTurn? = null) {
        val dest = output ?: return
        val home = local
        val uri = source?.track ?: proposal.ids.getOrNull(proposal.index) ?: return
        pauseCheck?.cancel()
        pendingPause.clear()
        unifiedTurn?.cancel(UnifiedStatus.REPLACED)
        unifiedTurn = mixed
        val loop = (orderMode?.repeat ?: track?.repeat) == "context"
        val expected = guard ?: track?.row?.uri?.takeIf { !home || it == uri }
        val generation = pauseGeneration
        work(Lane.PLAYBACK, if (home) dest.id to uri else null) { s ->
            if (home) ensureService()
            val receipt = StartReceipt(dest.id,uri,source,latest)
            val transport = Transport(s, dest.id, home, engineName=deviceName)
            val result = try {
                withContext(Dispatchers.IO) {
                    transport.command("start", uri, queue = proposal.window(loop), guard = expected, source=source,
                        beforeWrite = mixed?.let { turn -> {
                            if (!vault.enabled || vault.libraryKey != turn.owner) throw Expired()
                            turn.beforeWrite()
                        } }) { _, _ -> }
                }
            } catch (e: Exception) {
                if (mixed != null && !mixed.cancelled && retryable(e) && home && receipt.accepts(latest) &&
                    session === s && local && generation == pauseGeneration) {
                    update(latest, confirmed = proposal)
                    mixed.accept(latest)
                    mixed.protectTail(scope, this@OrbitController, latest)
                } else mixed?.cancel(UnifiedStatus.FAILED)
                throw e
            }
            fun valid() = session === s && output?.id == dest.id && local == home && generation == pauseGeneration
            fun sdkMatch() = if (home) latest?.takeIf(receipt::accepts) else null
            fun commit(item:Now, data:com.google.gson.JsonObject?) {
                pendingOrder = null
                if (home) update(item, confirmed = proposal.takeIf { source==null })
                else data?.let(::acceptConnect)
                if (mixed != null && unifiedTurn === mixed) {
                    if (mixed.cancelled && mixed.matches(latest) && latest?.playing == true) toggle()
                    else {
                        mixed.accept(latest)
                        mixed.protectTail(scope, this@OrbitController, latest)
                    }
                }
            }
            if (!valid()) {
                mixed?.cancel(UnifiedStatus.REPLACED)
                return@work
            }
            val immediate = sdkMatch() ?: result?.takeIf(receipt::accepts)
            if (immediate != null) {
                commit(immediate,transport.lastRead)
                if (orderMode != null && orderMode != immediate.mode()) changeOrder(s, immediate, orderMode)
                if (home) sdk?.control("sample")
                return@work
            }

            // The PUT has already been sent. Release the playback lane; a later user
            // action cancels this observer, never the other way round.
            val observer = CoroutineScope((owner ?: return@work)+Dispatchers.Main.immediate).launch {
                if (home) sdk?.control("sample")
                withTimeoutOrNull(2300L) {
                    snapshotFlow { track }.first { sdkMatch()!=null || !valid() }
                }
                if (!valid()) return@launch
                var data:com.google.gson.JsonObject? = null
                if (sdkMatch()==null) {
                    try { data=withContext(Dispatchers.IO) { s.call("/me/player") } }
                    catch (_:java.io.IOException) { /* SDK evidence still counts */ }
                }
                if (!valid()) return@launch
                val live=data?.let(::now)
                val matched=sdkMatch() ?: live?.takeIf(receipt::accepts)
                if (matched != null) {
                    commit(matched,data)
                    if (orderMode != null && orderMode != matched.mode()) chooseOrder(orderMode)
                } else {
                    // Track identity alone is enough to display playback, but never
                    // enough to adopt an unconfirmed context or replace a queue.
                    if (data!=null && receipt.heard(live) && !home) acceptConnect(data)
                    if (!receipt.heard(latest) && !receipt.heard(live) && status.isBlank()) {
                        status = WAITING_FOR_PLAYER
                        withTimeoutOrNull(3500L) {
                            snapshotFlow { track }.first { receipt.heard(it) || !valid() }
                        }
                        if (status==WAITING_FOR_PLAYER) status=""
                    }
                }
            }
            confirmation = observer
            observer.invokeOnCompletion {
                if (confirmation === observer) confirmation = null
                if (mixed?.status == UnifiedStatus.STARTING) mixed.cancel(UnifiedStatus.FAILED)
            }
        }
    }

    private var confirmation by mutableStateOf<Job?>(null)
    private fun cancelConfirmation() {
        confirmation?.cancel()
        confirmation=null
        if (status==WAITING_FOR_PLAYER) status=""
    }

    private var pauseGeneration = 0L
    private var reframe = false
    private var nextRefillAt = 0L
    private fun refillIfNeeded(n: Now) {
        if (confirmation?.isActive == true || n.context!=null || playerBusy || pauseCheck?.isActive == true || n.shuffle || !queue.cursor(n).valid) return
        if (!reframe && !queue.needsRefill(n)) return
        val time = SystemClock.elapsedRealtime()
        if (time < nextRefillAt) return
        nextRefillAt = time + 5000
        applyQueue(n, queue.rows, refill = true)
    }

    // Pause the renderer immediately; verify Connect without following a handoff.
    private fun pauseHere(id:String,uri:String){
        val s=session?:return
        fun stillHere()=local && mine==id && track?.matches(id,uri)==true
        pauseCheck=scope.launch {
            sdk?.control("pause")
            delay(450)
            if(!stillHere())return@launch
            try{
                val job=currentCoroutineContext().job
                val n=withContext(Dispatchers.IO){
                    Transport(s,id,true).command("pause",uri, beforeWrite = { job.ensureActive() }) {
                        step,_ -> job.ensureActive();stage("pause $step")
                    }
                }
                stage("pause matched="+(n?.matches(id,uri)==true)+" playing="+n?.playing)
            }catch(e:Exception){
                if(e is CancellationException)throw e
                stage("pause check "+reason(e))
            }
            delay(350)
            if(stillHere() && track?.playing==true)sdk?.control("pause")
        }
    }
    internal var showOrder by mutableStateOf(false)
    private var pendingOrder: Now? = null

    internal fun chooseOrder(order: Order) {
        val n = track ?: return
        if (!state.value.capabilities.canChangeMode) return
        work(Lane.PLAYBACK) { s -> changeOrder(s, n, order) }
    }

    private suspend fun changeOrder(s: Session, n: Now, order: Order) {
        val generation = pauseGeneration
        val confirmed = withContext(Dispatchers.IO) { s.setOrder(n, order) }
        if (generation != pauseGeneration || track?.phone != n.phone || track?.row?.uri != n.row.uri) return
        if (local) {
            update(confirmed)
            if (queue.cursor(confirmed).valid && !confirmed.shuffle &&
                ((n.repeat == "context") != (confirmed.repeat == "context") || n.shuffle)) {
                // Rebase a short tail too, e.g. enabling loop on the last track while paused.
                reframe = true
                if (!confirmed.playing) pendingOrder = confirmed
            }
        } else {
            val data = withContext(Dispatchers.IO) { s.call("/me/player") }
            if (generation != pauseGeneration || output?.id != n.phone) return
            acceptConnect(data)
        }
        status = if (confirmed.repeat == order.repeat && confirmed.shuffle == order.shuffle)
            order.label else "等待设备确认播放模式"
        showOrder = false
    }

    // Spotify has no arbitrary remove/reorder call. Replace only our own URI window.
    // Editing a paused queue must never start audio. Defer the write to explicit resume.
    internal fun applyQueue(expected: Now, rows: List<Row>, resume: Boolean = false, refill: Boolean = false, done: () -> Unit = {}) {
        val n=track ?: return
        if (!local || playerBusy || n.phone!=expected.phone || n.row.uri!=expected.row.uri || n.shuffle) return
        val old = queue
        val generation = pauseGeneration
        val index = old.cursor(n).index
        if (index < 0) return
        val next = if (refill) old.at(index) else OrbitQueue(rows, index)
        if (!next.cursor(n).valid) return
        fun commit() {
            reframe = false
            queue=next.observe(null, n)
            state.value=localSnapshot(n)
            pendingOrder=if(!resume && !n.playing) n else null
            done()
        }
        if(!resume && !n.playing) { commit();return }
        if(resume && local) ensureService()
        work(Lane.PLAYBACK, if (resume) n.phone to n.row.uri else null) { s ->
            val data = withContext(Dispatchers.IO) { s.call("/me/player") }
            val live = now(data)
            if (generation != pauseGeneration || queue !== old || !local || track != n ||
                pauseCheck?.isActive == true || live?.repeat != n.repeat ||
                !remoteAllowed(data, n.phone, if (resume) "play" else "seek")) throw Moved()
            if (!validWindow(data, n, latest?.let(::estimate) ?: return@work)) {
                discardQueue()
                state.value = localSnapshot(n)
                throw Moved()
            }
            val body = queueBody(n, live, next.rows, resume, next.index)
            withContext(Dispatchers.IO) {
                s.call("/me/player/play?" + form("device_id" to n.phone), "PUT", body)
            }
            if (generation == pauseGeneration && queue === old && local && track?.phone == n.phone &&
                track?.row?.uri == n.row.uri) {
                commit()
                track?.let { state.value = localSnapshot(it) }
                sdk?.control("sample")
            }
        }
    }
    internal fun control(op:String,ms:Int=0){
        cancelConfirmation()
        unifiedTurn?.controlIntent(op)
        stage("control $op local=$local")
        if(local && op=="pause"){
            playbackHandoff.supersedeSpotify()
            pauseGeneration++
            val n=track?:return
            if(!n.playing && !playerBusy)pendingPause.arm(n,SystemClock.elapsedRealtime())
            if(!n.playing || pauseCheck?.isActive==true)return
            pauseHere(mine,n.row.uri ?: return)
            return
        }
        val n=track?:return
        val uri=n.row.uri?:return
        pendingPause.clear()
        pauseCheck?.cancel()
        if(op=="play" && pendingOrder!=null && !n.playing) {
            applyQueue(n,queue.rows,resume=true)
            return
        }
        if(local && op in setOf("play","seek")){
            if(op=="play") {
                playbackHandoff.requestSpotify(mine, uri)
                ensureService()
            }
            sdk?.control(op,ms);return
        }
        if (local && (op == "previous" || op == "next")) {
            if (queue.cursor(n).valid && !n.shuffle) {
                val at = queue.stepIndex(n, op == "next")
                if (at == null) control("seek") else sendStart(queue.at(at), guard = uri)
            } else {
                if (!n.playing) playbackHandoff.requestSpotify(mine, null)
                sdk?.control(op)
            }
        }
    }
    internal var connectInfo by mutableStateOf<ConnectInfo?>(null)
        private set
    internal var connectSong by mutableStateOf<Row?>(null)
        private set
    internal var queueOnly by mutableStateOf(false)
        private set
    private var panelRevision = 0

    internal fun showDevices() = openConnect(false,null)
    internal fun showConnectQueue() = openConnect(true,null)
    internal fun addToConnect(row: Row) = openConnect(false,row)

    private fun openConnect(onlyQueue: Boolean, song: Row?) {
        if(session==null || Lane.TRANSFER in tasks) return
        panelRevision++
        devices=emptyList();source=null;connectInfo=null
        queueOnly=onlyQueue
        connectSong=song
        deviceSheet=true
        val revision = panelRevision
        scope.launch {
            snapshotFlow { devicesBusy }.first { !it }
            if (deviceSheet && revision == panelRevision) refreshConnect()
        }
    }
    internal fun refreshConnect() {
        if(devicesBusy) return
        work(Lane.DEVICES) { s -> readDevices(s) }
    }
    private suspend fun readDevices(s:Session) {
        val observed = latest
        val route = output
        val revision = panelRevision
        val onlyQueue = queueOnly
        val (info, data, list) = withContext(Dispatchers.IO) { s.readConnect(onlyQueue) }
        if (!deviceSheet || revision != panelRevision || session !== s) return
        if (list != null && mine.isBlank()) sdk?.confirm(list)
        if (deviceSheet && !playerBusy && latest === observed && route == output && info.current != null)
            acceptConnect(data)
        devices=info.devices.sortedByDescending{it.id==mine}
        source=info.current
        connectInfo=info
        stage("devices="+devices.size+" localActive="+(source?.phone==mine)+" queue="+info.upcoming.size)
    }

    internal fun submitConnect(expected:ConnectInfo,action:ConnectWrite) {
        if (devicesBusy || !deviceSheet || connectInfo!==expected) return
        work(Lane.DEVICES) { s ->
            val live=withContext(Dispatchers.IO) {
                parseConnect(expected.devices,s.call("/me/player"))
            }
            val (method,path)=connectWrite(expected,live,action)
            if (!deviceSheet || connectInfo!==expected) return@work
            // A failed response can still mean that Spotify queued the song. Never resubmit automatically.
            connectSong=null
            connectInfo=null
            source=null
            devices=emptyList()
            try {
                withContext(Dispatchers.IO) { s.call(path,method) }
            } catch(e:java.io.IOException) {
                status="未确认提交 · "+reason(e)+"，请刷新核对"
                return@work
            }
            if (action is ConnectWrite.Add && local && expected.active?.id == mine) {
                // Never overwrite an explicit Connect insertion with our own next window.
                discardQueue()
                track?.let { state.value = localSnapshot(it) }
            }
            delay(450)
            try { readDevices(s) }
            catch(e:java.io.IOException) { status="已提交，请刷新核对";return@work }
            status=when(action){
                is ConnectWrite.Add->"已向 Spotify 提交入队请求"
                is ConnectWrite.Volume->if(connectInfo?.active?.id==expected.active?.id &&
                    connectInfo?.volume==action.percent) "音量已更新" else "音量变更待确认，请刷新"
            }
        }
    }


    internal fun switch(to: Output, close:()->Unit) {
        if (queueOnly || !deviceSheet || connectInfo?.stateError != null) return
        val revision = panelRevision
        if (to !in devices || playerBusy || devicesBusy || pauseCheck?.isActive == true) return
        val previous = source
        val localStart = if (previous?.playing == true && previous.phone != to.id && to.id == mine)
            to.id to previous.row.uri else null
        work(Lane.TRANSFER, localStart) { s ->
            val data = withContext(Dispatchers.IO) {
                if (previous != null && previous.phone != to.id) handoff(s, previous, to.id)
                else s.call("/me/player")
            }
            val next = now(data)
            if (previous == null && next == null && data.obj("device") == null) {
                if (local && to.id != mine) stopLocal()
                output = to
                update(null)
            } else {
                if (next?.phone != to.id || activeOutput(data)?.id != to.id) throw Moved()
                if (previous?.phone != to.id) discardQueue()
                if (localStart != null && !next.playing) playbackHandoff.cancelSpotify()
                acceptConnect(data)
                if (local) {
                    if (next.playing) ensureService()
                    sdk?.control("sample")
                }
            }
            if (deviceSheet && revision == panelRevision) close()
            status = if (previous != null && next != null && previous.playing != next.playing)
                "已切换，设备播放状态已变化" else ""
        }
    }
    internal fun openSpotify(){
        val open=activity.packageManager.getLaunchIntentForPackage("com.spotify.music")
        if(open!=null)activity.startActivity(open) else status="本机未找到 Spotify"
    }
    internal fun original(uri:String?){
        if(uri==null || !uri.matches(Regex("spotify:(track|playlist|album|artist):[A-Za-z0-9]{22}")))return
        val url="https://open.spotify.com/"+uri.removePrefix("spotify:").replace(':','/')
        val external=Intent(Intent.ACTION_VIEW,url.toUri())
        val choice=Intent.createChooser(external,"在其他应用打开").apply {
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(activity.componentName))
        }
        runCatching { activity.startActivity(if(activity.packageManager.getLaunchIntentForPackage("com.spotify.music")!=null)
            external.setPackage("com.spotify.music") else choice) }.onFailure { status="未找到打开链接的应用" }
    }
}
