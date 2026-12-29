package io.github.lizhongpin167.nightwave.ui

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import io.github.lizhongpin167.nightwave.R

internal data class CloudSlot(val id: String, val enabled: Boolean = true)

private fun cloudDefaults(provider: String) = when (provider) {
    "qq" -> listOf("lists", "daily", "radio", "picks", "ranks", "albums", "new")
    else -> error("Unsupported home provider")
}.map { CloudSlot(it) }

private fun cloudKey(provider: String) = "cloud.$provider.v1"

// Keep hidden sections in place. Newly introduced sections follow the saved order.
private fun SharedPreferences.cloudSlots(provider: String) =
    resolveCloudSlots(provider, getString(cloudKey(provider), null))

internal fun resolveCloudSlots(provider: String, layout: String?): List<CloudSlot> {
    val defaults = cloudDefaults(provider)
    val remaining = defaults.associateBy { it.id }.toMutableMap()
    val saved = layout.orEmpty().split(';').mapNotNull { token ->
        remaining.remove(token.removePrefix("-"))?.copy(enabled = !token.startsWith("-"))
    }
    return (saved + remaining.values).takeIf { slots -> slots.any { it.enabled } } ?: defaults
}

@Composable internal fun cloudHomeOrder(provider: String): List<String> {
    val prefs = LocalContext.current.getSharedPreferences("home_layout", 0)
    fun read() = prefs.cloudSlots(provider).filter { it.enabled }.map { it.id }
    var order by remember(prefs, provider) { mutableStateOf(read()) }
    DisposableEffect(prefs, provider) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == cloudKey(provider)) order = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return order
}

@Composable private fun cloudSlotTitle(id: String): String = when (id) {
    "daily" -> word(R.string.qq_disc_daily)
    "radio" -> word(R.string.qq_disc_radio)
    "picks" -> word(R.string.qq_disc_recommended)
    "lists" -> qqPersonalTitle()
    "ranks" -> word(R.string.qq_disc_charts)
    "albums" -> word(R.string.qq_disc_releases)
    "new" -> word(R.string.qq_disc_new_tracks)
    else -> id
}

@Composable internal fun CloudHomeEntry(provider: String) {
    var show by remember(provider) { mutableStateOf(false) }
    Entry(Icons.Outlined.DashboardCustomize, "首页与内容") { show = true }
    if (!show) return
    val prefs = LocalContext.current.getSharedPreferences("home_layout", 0)
    var draft by remember(prefs, provider) { mutableStateOf(prefs.cloudSlots(provider)) }
    val valid = draft.any { it.enabled }
    val english = language().current == Language.EN
    WaveSheet({ show = false }, frost = true) {
        val scroll = rememberLazyListState()
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 604.dp)
            .fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.home_edit), Modifier.weight(1f), fontWeight = FontWeight.Bold,
                    fontSize = 21.sp, lineHeight = 27.sp)
                WaveTextButton({
                    val value = draft.joinToString(";") { if (it.enabled) it.id else "-" + it.id }
                    prefs.edit { putString(cloudKey(provider), value) }
                    show = false
                }, enabled = valid) { Text(word(R.string.done)) }
            }
            val hint = if (valid) {
                if (english) "Long press a handle to reorder" else "长按左侧手柄拖动排序"
            } else {
                if (english) "Keep at least one section visible" else "请至少保留一个栏目"
            }
            Text(hint, Modifier.padding(horizontal = 6.dp), fontSize = 13.sp, lineHeight = 18.sp,
                color = if (valid) LocalContentColor.current.copy(alpha = .72f) else MaterialTheme.colorScheme.error)
            LazyColumn(Modifier.weight(1f, fill = false).padding(vertical = 10.dp),
                state = scroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(draft, key = { _, slot -> slot.id }) { index, slot ->
                    val label = cloudSlotTitle(slot.id)
                    val drag = rememberRowDrag(scroll, slot.id)
                    Row(Modifier.rowMotion(this, drag).fillMaxWidth()
                        .background(Accent.copy(alpha = if (slot.enabled) .10f else .035f), RoundedCornerShape(18.dp))
                        .padding(vertical = 2.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        DragGrip(label, drag, index, draft.lastIndex, { from, to ->
                            val first = scroll.firstVisibleItemIndex
                            if (first == from || first == to)
                                scroll.requestScrollToItem(first, scroll.firstVisibleItemScrollOffset)
                            draft = draft.moved(from, to)
                        })
                        Text(label, Modifier.weight(1f).padding(end = 6.dp), fontSize = 15.sp,
                            fontWeight = FontWeight.Medium, color = LocalContentColor.current.copy(
                                alpha = if (slot.enabled) 1f else .65f))
                        WaveSwitch(slot.enabled, { enabled ->
                            draft = draft.map { if (it.id == slot.id) it.copy(enabled = enabled) else it }
                        }, Modifier.width(52.dp).heightIn(min = 48.dp).semantics { contentDescription = label })
                    }
                }
                item { WaveTextButton({ draft = cloudDefaults(provider) }) { Text(word(R.string.change_layout)) } }
            }
        }
    }
}
