package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

internal enum class Block(val title: String, val initial: Int = 8, val limit: Int = 20) {
    SHORTCUTS("快捷歌单", 4, 8), TOP("最近常听",12,50), HISTORY("最近播放", 8,50),
    ARTISTS("偏爱的歌手",12,50), LISTS("我的歌单",12,50), ALBUMS("收藏专辑",12,50), LIKES("最近收藏",16,50),
    HALF("半年挚爱",12,50), YEAR("长期偏爱",12,50), RECORDS("收藏里的专辑",12,50),
    HERO("快捷入口", 3, 3), NEW("最近添加"), DISCOVER("挖掘专辑"), FAVORITES("我的收藏")
}

internal data class Slot(val block: Block, val count: Int = block.initial, val enabled: Boolean = true)

internal fun defaultHome(online: Boolean) = run {
    (if (online) listOf(Block.SHORTCUTS, Block.TOP, Block.HISTORY, Block.ARTISTS, Block.HALF, Block.LISTS, Block.ALBUMS, Block.RECORDS, Block.YEAR, Block.LIKES)
     else listOf(Block.HERO, Block.NEW, Block.DISCOVER, Block.LISTS, Block.HISTORY, Block.FAVORITES))
        .map { Slot(it, enabled = it != Block.ALBUMS && (online || it !in listOf(Block.HISTORY, Block.FAVORITES))) }
}

internal fun List<Slot>.encodeHome() = joinToString(";") { "${it.block.name}:${it.count}:${it.enabled}" }

internal fun decodeHome(online: Boolean, raw: String?): List<Slot> {
    val remaining = defaultHome(online).associateBy { it.block.name }.toMutableMap()
    val slots = raw.orEmpty().split(';').mapNotNull {
        val fields = it.split(':')
        val base = remaining.remove(fields.first()) ?: return@mapNotNull null
        base.copy(count = fields.getOrNull(1)?.toIntOrNull()?.coerceIn(1, base.block.limit) ?: base.count,
            enabled = fields.getOrNull(2)?.toBooleanStrictOrNull() ?: base.enabled)
    }
    return slots + remaining.values
}

private fun keyFor(online: Boolean) = if (online) "stream.v1" else "local.v1"

@Composable internal fun homeLayout(online: Boolean): List<Slot> {
    val prefs = LocalContext.current.getSharedPreferences("home_layout", 0)
    val key = keyFor(online)
    fun read() = decodeHome(online, prefs.getString(key, null))
    var slots by remember(prefs, key) { mutableStateOf(read()) }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, name ->
            if (name == key) slots = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return slots
}

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    if (from !in indices || to !in indices || from == to) this
    else toMutableList().apply { add(to, removeAt(from)) }

@Composable internal fun HomeEditor(online: Boolean, pins: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    Entry(Icons.Outlined.DashboardCustomize,"首页与内容") { show = true }
    if (!show) return
    val prefs = LocalContext.current.getSharedPreferences("home_layout", 0)
    val original = homeLayout(online)
    var draft by remember { mutableStateOf(original) }
    val scroll = rememberLazyListState()
    val touch = LocalTouch.current
    fun save() {
        prefs.edit { putString(keyFor(online), draft.encodeHome()) }
        show = false
    }
    WaveSheet({ show=false },frost=true) {
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(word(R.string.home_edit),Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=21.sp)
                WaveTextButton({touch.play();save()}) { Text(word(R.string.done)) }
            }
            Text((if(online)displayLabel("在线听歌") else displayLabel("我的音乐"))+displayLabel(" · 长按排序，空栏目隐藏"),fontSize=13.sp,
                color=LocalContentColor.current.copy(alpha=.72f))
            LazyColumn(Modifier.weight(1f,fill=false).padding(vertical=10.dp),state=scroll) {
                itemsIndexed(draft,key={_,it->it.block.name}) { i, slot ->
                    val block = slot.block
                    fun update(next: Slot) { draft=draft.map { if(it.block==block) next else it } }
                    val drag = rememberRowDrag(scroll, block.name)
                    Row(Modifier.rowMotion(this, drag).fillMaxWidth().padding(vertical=3.dp)
                        .background(Accent.copy(alpha=if(slot.enabled).10f else .035f),RoundedCornerShape(18.dp))
                        .padding(end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        DragGrip(block.title,drag,i,draft.lastIndex,{from,to->draft=draft.moved(from,to)})
                        Text(displayLabel(block.title),Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.Medium)
                        for (dir in listOf(-1,1)) {
                            if(dir==1) Text(slot.count.toString(),fontSize=14.sp)
                            WaveIconButton({
                                touch.play(TouchCue.Tick)
                                update(slot.copy(count=slot.count+dir))
                            }, Modifier.size(36.dp), enabled=slot.enabled && slot.count+dir in 1..block.limit) {
                                Icon(if(dir<0) Icons.Outlined.Remove else Icons.Outlined.Add,(if(dir<0)displayLabel("减少") else displayLabel("增加"))+displayLabel(block.title),Modifier.size(17.dp))
                            }
                        }
                        WaveSwitch(slot.enabled,{update(slot.copy(enabled=it))})
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                WaveTextButton({touch.play();draft=defaultHome(online)}) {Text(word(R.string.change_layout))}
                if(pins!=null) WaveTextButton({save();pins()}) {Text(word(R.string.choose_quick))}
            }
        }
    }
}
