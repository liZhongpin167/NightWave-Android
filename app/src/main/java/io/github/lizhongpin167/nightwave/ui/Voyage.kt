package io.github.lizhongpin167.nightwave.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*

internal val libraryRoutes = setOf("搜索","我的歌单","我的收藏","最近播放","最近添加","全部歌曲","本机音乐","歌手","专辑")
private val scenes = listOf(R.drawable.voyage_0,R.drawable.voyage_1,R.drawable.voyage_2,R.drawable.voyage_3,R.drawable.voyage_4,R.drawable.voyage_5)
@Composable internal fun homePrompt(): String {
    if (LocalActiveRail.current == Rail.Bottom || LocalShortWindow.current) return "NightWave"
    return if (language().current == Language.EN) "What would you like to hear today?" else "今天想听点什么？"
}

@Composable internal fun welcomeTitle(name:String):String {
    val hour by produceState(java.time.LocalTime.now().hour) {
        while(true){value=java.time.LocalTime.now().hour;delay(60000)}
    }
    val salutation=when(hour){in 5..10->"早上好";in 11..13->"中午好";in 14..17->"下午好";else->"晚上好"}
    val prefix=displayLabel(salutation)
    return if(name.isBlank()) prefix else prefix + (if(language().current==Language.EN) ", " else "，") + name
}
@Composable internal fun Panel(content:@Composable ColumnScope.()->Unit) {
    GlassGroup(23.dp, MaterialTheme.colorScheme.surface, PaddingValues(horizontal = 16.dp), content)
}
@Composable internal fun ProfileAvatar(avatar: String, label: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (avatar.isBlank()) {
            Image(painterResource(R.drawable.starlight_bg), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            Image(painterResource(R.drawable.wave_launch), displayLabel(label), Modifier.fillMaxSize().graphicsLayer {
                scaleX = 1.2f
                scaleY = 1.2f
            })
        } else {
            AsyncImage(avatar, displayLabel(label), Modifier.matchParentSize(),
                error = painterResource(R.drawable.wave_launch), contentScale = ContentScale.Crop)
        }
    }
}

@Composable internal fun Entry(icon:ImageVector,label:String,info:String="",action:()->Unit) =
    PreferenceRow(icon, label, info, false, action)

@Composable private fun PreferenceRow(icon:ImageVector,label:String,info:String,path:Boolean,action:()->Unit) {
    Row(Modifier.fillMaxWidth().waveClick(onClick=action).heightIn(min=54.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(22.dp),tint=Accent)
        Text(displayLabel(label),Modifier.weight(1f).padding(start=13.dp, end=6.dp, top=8.dp, bottom=8.dp),fontWeight=FontWeight.Medium,fontSize=15.sp)
        if (info.isNotEmpty()) Text(displayLabel(info),Modifier.widthIn(max=if (path) 146.dp else 120.dp),maxLines=if (path) 1 else 2,
            textAlign=androidx.compose.ui.text.style.TextAlign.End,
            overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,fontSize=13.sp,color=LocalContentColor.current.copy(alpha=.65f))
        Icon(Icons.Outlined.ChevronRight,null,Modifier.padding(start=7.dp).size(18.dp),tint=LocalContentColor.current.copy(alpha=.6f))
    }
}
@Composable internal fun Rule() = HorizontalDivider(Modifier.padding(start = if (LocalMiuix.current) 0.dp else 35.dp), thickness = .5.dp, color = LocalContentColor.current.copy(alpha=.13f))
@Composable private fun Heading(name:String,open:(String)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(displayLabel(name),Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
        WaveTextButton({open(name)}) { Text(word(R.string.all));Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp)) }
    }
}

private val homeTrackGap = 16.dp
private val homeCardGap = 12.dp

/** Width after the navigation rail and both page insets, not the device's display size. */
internal fun homeTrackColumns(space: Dp, fontScale: Float): Int {
    // A cover, two gutters, playing indicator and overflow menu stay fixed; let the text grow.
    val minimum = 136.dp + 168.dp * fontScale.coerceAtLeast(1f)
    return ((space + homeTrackGap) / (minimum + homeTrackGap)).toInt().coerceIn(1, 3)
}

internal fun homeListSide(space: Dp, fontScale: Float): Dp {
    if (space < 540.dp) return ((space + 36.dp) * .405f).coerceIn(132.dp, 178.dp)
    val target = 154.dp + 46.dp * (fontScale - 1f).coerceIn(0f, 1f)
    val columns = ((space + homeCardGap) / (target + homeCardGap)).toInt().coerceAtLeast(2)
    return ((space + homeCardGap) / columns - homeCardGap).coerceAtMost(216.dp)
}

@Composable private fun HomeTrackLine(
    songs: List<Track>, columns: Int, queue: List<Track>, model: PlayerModel, add: (Track) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(homeTrackGap)) {
        repeat(columns) { col ->
            Box(Modifier.weight(1f)) {
                songs.getOrNull(col)?.let { t ->
                    key(t.id) { TrackRow(t, model, { model.play(t, queue) }, { add(t) }) }
                }
            }
        }
    }
}

@Composable internal fun VoyageRoot(state:LazyListState,
    tab:Int,songs:List<Track>,all:List<Track>,sources:List<Source>,lists:List<Playlist>,model:PlayerModel,
    nickname:String,avatar:String,greet:Boolean,edit:()->Unit,welcome:(Boolean)->Unit,
    open:(String)->Unit,add:(Track)->Unit,sleep:()->Unit
) {
    val library=remember(all,sources) {
        val ids=sources.mapTo(hashSetOf()) { it.id }
        all.filter { it.sourceId in ids || it.cloud && (it.favorite || it.recent>0) }
    }
    val scope by model.libraryScope.collectAsState()
    var featured by rememberSaveable(scope) { mutableStateOf("") }
    val hero = remember(songs,tab,featured) {
        if(tab!=0) emptyList() else listOf(
            stableHero(songs,featured),
            localFavoriteArt(songs),
            songs.maxByOrNull { it.recent }?.takeIf { it.recent>0 })
    }
    LaunchedEffect(hero.firstOrNull()?.id) { hero.firstOrNull()?.let { featured=it.id } }
    val latest=remember(songs,tab){if(tab==0)songs.sortedByDescending {it.modified} else emptyList()}
    val counts=remember(songs,all){listOf(songs.count{it.favorite},songs.count{it.recent>0},
        artistCount(songs),albumCount(songs),all.count{it.downloadPath.isNotBlank()})}
    val layout = homeLayout(false)
    val extra = remember(songs,layout,tab) {
        layout.filter { tab==0 && it.enabled && it.block in listOf(Block.FAVORITES,Block.HISTORY) }
            .associate { it.block to if(it.block==Block.HISTORY) songs.filter{t->t.recent>0}.sortedByDescending{t->t.recent}
                else songs.filter{t->t.favorite} }
    }
    val bottom=LocalLibraryBottomPadding.current
    val homeSpace = LocalPageWidth.current.dp - 36.dp
    val fontScale = LocalDensity.current.fontScale
    val columns = homeTrackColumns(homeSpace, fontScale)
    val blocks = layout.filter { it.enabled }
    // Only combine adjacent sections. Custom order and hidden blocks remain authoritative.
    val listsAfterHero = blocks.zipWithNext().firstOrNull {
        it.first.block == Block.HERO && it.second.block == Block.LISTS
    }?.second?.takeIf { songs.isNotEmpty() && homeSpace < 540.dp }
    LibraryLanding(tab == 1) {
    LazyColumn(Modifier.fillMaxSize(),state=state,contentPadding=PaddingValues(18.dp,10.dp,18.dp,bottom+20.dp),
        verticalArrangement=Arrangement.spacedBy(if(tab==0) 8.dp else 14.dp)) {
        when(tab) {
            0 -> {
                if(songs.isEmpty()) item { Panel { Entry(WaveIcons.Storage,"管理来源"){open("管理来源")} } }
                blocks.forEach { slot ->
                    when (slot.block) {
                        Block.HERO -> if(songs.isNotEmpty()) {
                            item("home-hero") {
                                HomeHighlights(hero, counts, slot.count, open, listsAfterHero?.let { lists.take(it.count) }.orEmpty(), songs) {
                                    val first = hero[0]
                                    val queue = if (first == null) songs.shuffled()
                                        else listOf(first) + songs.filterNot { it.id == first.id }.shuffled()
                                    model.play(queue.first(), queue)
                                    featured = queue.getOrNull(1)?.id ?: queue.first().id
                                }
                            }
                        }
                        Block.NEW -> if(latest.isNotEmpty()) {
                            item { Heading("最近添加",open) }
                            item {
                                val lines = remember(latest, slot.count, columns) {
                                    latest.take(slot.count).chunked(columns)
                                }
                                val pages=androidx.compose.foundation.pager.rememberPagerState { (lines.size+3)/4 }
                                androidx.compose.foundation.pager.HorizontalPager(state=pages,pageSpacing=12.dp,
                                    verticalAlignment=Alignment.Top,modifier=Modifier.fillMaxWidth()) { page ->
                                    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                        for (i in page*4 until minOf(page*4+4, lines.size))
                                            HomeTrackLine(lines[i], columns, latest, model, add)
                                        if (lines.size > 4) repeat((page*4+4-lines.size).coerceAtLeast(0)) { Spacer(Modifier.height(56.dp)) }
                                    }
                                }
                            }
                        }
                        Block.DISCOVER -> item { Discovery(songs,open,slot.count) }
                        Block.LISTS -> if(lists.isNotEmpty() && listsAfterHero == null) {
                            item("home-lists-title") { Heading("我的歌单",open) }
                            item("home-lists") {
                                key(scope) {
                                    LocalShortcuts(songs, lists.take(slot.count), homeSpace, fontScale, open)
                                }
                            }
                        }
                        else -> {
                            val rows=extra[slot.block].orEmpty()
                            if(rows.isNotEmpty()) {
                                item { Heading(slot.block.title,open) }
                                items(rows.take(slot.count).chunked(columns)) { line ->
                                    HomeTrackLine(line, columns, rows, model, add)
                                }
                            }
                        }
                    }
                }
            }
            1 -> {
                if (sources.size > 1) item(key = "quickSources") {
                    ScopeStrip(sources, library, scope, model::chooseLibrary)
                }
                val showGallery = counts[0] > 0 || lists.isNotEmpty()
                item(key = "localRoutes") {
                    Row(Modifier.fillMaxWidth().scopeArrival(scope), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LocalDirectoryEntry(Modifier.weight(1f), WaveIcons.LibraryMusic, "全部歌曲", songs.size, open)
                        LocalDirectoryEntry(Modifier.weight(1f), Icons.AutoMirrored.Outlined.QueueMusic, "我的歌单", lists.size, open)
                    }
                }
                if (showGallery) item(key = "localGallery") {
                    Box(Modifier.fillMaxWidth().scopeArrival(scope)) {
                        key(scope) { LocalGallery(songs, lists, counts[0], open) }
                    }
                }
                item(key = "localBrowse") { Box(Modifier.fillMaxWidth().scopeArrival(scope)) { ShelfPair({ Panel {
                    Entry(Icons.Outlined.Person,"歌手",counts[2].toString()){open("歌手")};Rule()
                    Entry(WaveIcons.Album,"专辑",counts[3].toString()){open("专辑")};Rule()
                    Entry(Icons.Outlined.GraphicEq,"风格"){open("风格")}
                }} , { Panel {
                    if (counts[0] == 0) {
                        Entry(WaveIcons.FavoriteBorder,"我的收藏",counts[0].toString()){open("我的收藏")};Rule()
                    }
                    Entry(Icons.Outlined.History,"最近播放",counts[1].toString()){open("最近播放")};Rule()
                    Entry(Icons.Outlined.Folder,"文件夹"){open("文件夹")};Rule()
                    Entry(WaveIcons.Download,"已下载",counts[4].toString()){open("下载管理")}
                }}) } }
            }
            else -> {
                item {Panel {
                    Row(Modifier.fillMaxWidth().waveClick(onClick=edit).padding(vertical=15.dp),verticalAlignment=Alignment.CenterVertically) {
                        ProfileAvatar(avatar, "编辑头像和昵称", Modifier.size(48.dp).clip(CircleShape))
                        Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                            Text(if(nickname.isBlank()) word(R.string.my_sources) else nickname,fontWeight=FontWeight.Bold,fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(if(sources.isEmpty()) displayLabel("本机音乐") else sources.map { shownSource(sources,it) }.joinToString(" · "),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=LocalContentColor.current.copy(alpha=.65f))
                        }
                        Icon(Icons.Outlined.Edit,null,Modifier.size(17.dp),tint=Accent)
                    }
                    Rule();Entry(Icons.Outlined.Headphones,"音源管理",sources.find{it.id==scope}?.let{sourceTitle(sources,it)}?.takeLast(14)?:word(R.string.all_sources)){open("管理来源")}
                    Rule();Entry(WaveIcons.Storage,"切换音乐平台",word(R.string.my_music),LocalModePicker.current)
                }}
                item {Text(word(R.string.storage),fontSize=13.sp,color=LocalContentColor.current.copy(alpha=.7f))}
                item {
                    var cache by remember(model) { mutableStateOf<Long?>(null) }
                    ObservePlaybackCache(model) { cache = it }
                    Panel {

                        Entry(WaveIcons.Download,"下载管理",quantityLabel(R.plurals.song_count, counts[4])){open("下载管理")};Rule()
                        PreferenceRow(Icons.Outlined.Folder,"下载目录","Music/NightWave",path=true){open("下载目录")};Rule()
                        Entry(WaveIcons.Books,"播放缓存",playbackCacheText(cache)){open("播放缓存")}
                    }
                }
                item {Text(word(R.string.language_settings),fontSize=13.sp,color=LocalContentColor.current.copy(alpha=.7f))}
                item {Panel {
                    CommonPreferences(greet, welcome, { open("外观与动效") }, hasPlaybackPage = true);Rule()
                    HomeEditor(false);Rule()
                    Entry(Icons.Outlined.GraphicEq,"播放与下载"){open("播放与下载")};Rule()
                    Entry(WaveIcons.Lyrics,"歌词显示"){open("歌词显示")};Rule()
                    Entry(Icons.Outlined.Headphones,"音质"){open("音质")};Rule()
                    Entry(Icons.Outlined.Bedtime,"睡眠定时",action=sleep);Rule()
                    AboutEntry({ open(ABOUT_TITLE) })
                }}
            }
        }
    }
    }
}
internal fun homeHighlightWidth(space: Dp, count: Int, fontScale: Float): Dp {
    if (count <= 1) return space
    val scale = fontScale.coerceAtLeast(1f)
    val all = (space + homeCardGap) / count - homeCardGap
    // 32dp padding + 38dp trailing action + 8dp gap. Don't squeeze three labels into 610dp.
    val minimum = 78.dp + 158.dp * scale
    if (all >= minimum) return all
    // Keep part of the next cover visible when even two full titles would not fit.
    val peek = if (scale > 1.25f) .88f else .76f
    return (space * peek).coerceAtMost(maxOf(318.dp, minimum))
}

/** The artwork moves inside the card, never its touch bounds. */
@Composable internal fun HomeHighlights(hero: List<Track?>, counts: List<Int>, limit: Int,
                                         open: (String) -> Unit, pinned: List<Playlist> = emptyList(),
                                         songs: List<Track> = emptyList(), roam: () -> Unit) {
    val entries = (0 until limit.coerceIn(1, 3)).filter { it == 0 || counts[it - 1] > 0 }
    val row = rememberLazyListState()
    val motion = LocalNightMotion.current.decorative
    val compact = LocalShortWindow.current
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 540.dp) {
            val byId = remember(songs, pinned.isEmpty()) {
                if (pinned.isEmpty()) emptyMap() else songs.associateBy(Track::id)
            }
            val cells = (0 until entries.size + pinned.size).toList()
            GalleryStrip(cells, maxWidth, scale, { index ->
                entries.getOrNull(index)?.let { "action:$it" } ?: "list:" + pinned[index - entries.size].id
            }) { index ->
                val i = entries.getOrNull(index)
                if (i != null) {
                    val title = listOf("夜航漫游", "我的收藏", "最近播放")[i]
                    GalleryShortcut(displayLabel(title), Modifier.fillMaxWidth(), { art ->
                        val fallback = painterResource(scenes[i])
                        AsyncImage(hero[i]?.cover?.takeIf(String::isNotBlank), null, art,
                            placeholder = fallback, error = fallback, fallback = fallback, contentScale = ContentScale.Crop)
                    }) { if (i == 0) roam() else open(title) }
                } else LocalPlaylistShortcut(pinned[index - entries.size], byId, open)
            }
            return@BoxWithConstraints
        }
        val single = entries.size == 1
        val width = homeHighlightWidth(maxWidth, entries.size, scale)
        val height = when {
            compact -> 132.dp
            maxWidth < 540.dp -> (width * if (single) .40f else .52f).coerceIn(128.dp, 160.dp)
            else -> (width * if (single) .54f else .72f).coerceIn(158.dp, 220.dp)
        }
        LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(homeCardGap),
            flingBehavior = rememberSnapFlingBehavior(row, snapPosition = SnapPosition.Start)) {
            items(entries, key = { it }) { i ->
                val title = listOf("夜航漫游", "我的收藏", "最近播放")[i]
                val shape = waveShape(23.dp)
                Box(Modifier.width(width).heightIn(min = height).clip(shape)
                    .waveClick { if (i == 0) roam() else open(title) }) {
                    val fallback = painterResource(scenes[i])
                    AsyncImage(hero[i]?.cover?.takeIf(String::isNotBlank), null,
                        Modifier.matchParentSize().graphicsLayer {
                            if (motion && !single && size.width > 0f) {
                                val x = row.layoutInfo.visibleItemsInfo.firstOrNull { it.key == i }?.offset ?: 0
                                scaleX = 1.08f
                                scaleY = scaleX
                                translationX = -x.toFloat().coerceIn(-size.width, size.width) * .035f
                            }
                        }, placeholder = fallback, error = fallback, fallback = fallback, contentScale = ContentScale.Crop)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to Color(0x53040919), .32f to Color.Transparent, 1f to Color(0xe2070e20))))
                    Icon(listOf(Icons.Outlined.Sensors, WaveIcons.FavoriteBorder, Icons.Outlined.History)[i],
                        null, Modifier.padding(16.dp).size(22.dp), tint = Color.White)
                    // Reserve the top icon even when large text needs another line in split screen.
                    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .padding(start = 16.dp, top = 46.dp, end = 16.dp, bottom = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(displayLabel(title), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(if (i == 0) word(R.string.shuffle_one) else quantityLabel(R.plurals.song_count, counts[i - 1]),
                                color = Color.White.copy(alpha = .83f), fontSize = 12.sp,
                                maxLines = if (scale > 1.25f) 2 else 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.size(38.dp).background(Color.White.copy(alpha = .17f), CircleShape)
                            .border(1.dp, Color.White.copy(alpha = .28f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(if (i == 0) WaveIcons.PlayArrow else Icons.Outlined.ChevronRight,
                                null, Modifier.size(21.dp), tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun CommonPreferences(greet:Boolean, welcome:(Boolean)->Unit,
    openAppearance:()->Unit, hasPlaybackPage: Boolean = false) {
    TodayListeningEntry()
    Rule()
    Row(verticalAlignment=Alignment.CenterVertically) {
        Icon(Icons.Outlined.WavingHand,null,tint=Accent)
        Text(word(R.string.greeting),Modifier.weight(1f).padding(12.dp)); WaveSwitch(greet,welcome)
    };Rule()
    Entry(Icons.Outlined.DarkMode,"外观与动效"){openAppearance()}
    Rule()
    // Local playback already has the full Playback & Downloads screen.
    if (!hasPlaybackPage) {
        EffectsEntry(); Rule()
    }
    LanguagePreference()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ProfileEditor(name:String,image:String,close:()->Unit,save:(String,String)->Unit) {
    val context=LocalContext.current
    var nick by rememberSaveable {mutableStateOf(name)}
    var avatar by rememberSaveable {mutableStateOf(image)}
    var error by remember {mutableStateOf(false)}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri->
        if(uri!=null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            avatar=uri.toString();error=false
        }.onFailure{error=true}
    }
    VoyageDialog(onDismissRequest=close,title={Text(word(R.string.profile))},text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
            ProfileAvatar(avatar, "头像", Modifier.size(86.dp).clip(CircleShape).waveClick { picker.launch(arrayOf("image/*")) })
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                WaveTextButton({picker.launch(arrayOf("image/*"))}){Text(word(R.string.change_photo))}
                WaveTextButton({avatar=""}){Text(word(R.string.default_photo))}
            }
            if(error)Text(displayLabel("无法保留访问权限，请选择本机图片"))
            OutlinedTextField(nick,{if(it.length<=24)nick=it},Modifier.widthIn(max=400.dp).fillMaxWidth(),
                singleLine=true,label={Text(word(R.string.nickname))})
        }
    },confirmButton={WaveTextButton({save(nick.trim(),avatar)}){Text(word(R.string.save))}},dismissButton={WaveTextButton(close){Text(word(R.string.cancel))}})
}

