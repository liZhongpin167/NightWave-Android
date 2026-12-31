package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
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
     else listOf(Block.HERO, Block.LISTS, Block.DISCOVER, Block.NEW, Block.HISTORY, Block.FAVORITES))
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
    SettingsSheet({ show = false }) { finish ->
        HomeEditorPanel(online, original, pins, finish) { slots ->
            prefs.edit { putString(keyFor(online), slots.encodeHome()) }
        }
    }
}

private fun Slot.canStep(delta: Int) = enabled && (delta == -1 || delta == 1) && count + delta in 1..block.limit
internal fun Slot.stepped(delta: Int): Slot = if (canStep(delta)) copy(count = count + delta) else this

private val gripWidth = 48.dp
private val tapSize = 48.dp
private val switchWidth = 52.dp
private val switchGap = 12.dp
private val titleGap = 6.dp
private val rowEnd = 8.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun HomeEditorPanel(
    online: Boolean, original: List<Slot>, pins: (() -> Unit)?,
    finish: (() -> Unit) -> Unit = { it() }, save: (List<Slot>) -> Unit
) {
    var draft by remember(online) { mutableStateOf(original) }
    fun applyDraft(next: (() -> Unit)? = null) {
        val slots = draft
        finish { save(slots); next?.invoke() }
    }
    val scroll = rememberLazyListState()
    val ui = language()
    val labels = remember(online, ui) { defaultHome(online).associate { it.block to ui.label(it.block.title) } }
    val titleStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
    val countStyle = titleStyle.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val density = LocalDensity.current
    val fonts = LocalDisplayFonts.current
    val measurer = rememberTextMeasurer()
    // Measure once per font/locale, not per row. Every slot then lines up, even when 9 becomes 10.
    val (titleWidth, countWidth) = remember(labels, titleStyle, countStyle, density, fonts, measurer) {
        val widest = labels.values.maxOf { measurer.measure(fonts.annotate(it), titleStyle, softWrap = false).size.width }
        val number = (0..9).maxOf { measurer.measure("$it$it", countStyle, softWrap = false).size.width }
        with(density) { widest.toDp() to maxOf(26.dp, number.toDp() + 8.dp) }
    }
    val actions: @Composable () -> Unit = {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            WaveTextButton({ draft = defaultHome(online) }) { Text(word(R.string.change_layout)) }
            if (pins != null) WaveTextButton({ applyDraft(pins) }) { Text(word(R.string.choose_quick)) }
        }
    }
    val hint: @Composable () -> Unit = {
        Text(displayLabel(if (online) "在线听歌" else "我的音乐") + displayLabel(" · 长按排序，空栏目隐藏"),
            Modifier.padding(horizontal = 6.dp), fontSize = 13.sp, lineHeight = 18.sp,
            color = LocalContentColor.current.copy(alpha = .72f))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 8.dp)) {
        // Keep the two ends of a control row in reach on a tablet. Size against the sheet,
        // not the full display: the same editor may also open in a narrow split.
        val bodyWidth = minOf(maxWidth, 584.dp)
        val stepWidth = tapSize * 2 + countWidth
        val stacked = bodyWidth < gripWidth + titleWidth + titleGap + stepWidth + switchGap + switchWidth + rowEnd
        val inset = if (bodyWidth >= gripWidth + stepWidth + rowEnd) gripWidth else 0.dp
        // In a short landscape window keep Reset and Quick Playlists reachable by scrolling.
        val scrollActions = maxHeight < 360.dp * density.fontScale
        val scrollHint = maxHeight < 240.dp * density.fontScale
        Column(Modifier.width(bodyWidth).align(Alignment.TopCenter)) {
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.home_edit), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 27.sp)
                WaveTextButton({ applyDraft() }) { Text(word(R.string.done)) }
            }
            if (!scrollHint) hint()
            LazyColumn(Modifier.weight(1f, fill = false).padding(vertical = 10.dp), state = scroll,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(draft, key = { _, slot -> slot.block.name }) { i, slot ->
                    val block = slot.block
                    val label = labels.getValue(block)
                    fun update(change: (Slot) -> Slot) {
                        draft = draft.map { if (it.block == block) change(it) else it }
                    }
                    val drag = rememberRowDrag(scroll, block.name)
                    val stepper: @Composable () -> Unit = {
                        HomeStepper(slot, label, countStyle, countWidth) { delta -> update { it.stepped(delta) } }
                    }
                    Column(Modifier.rowMotion(this, drag).fillMaxWidth()
                        .background(Accent.copy(alpha = if (slot.enabled) .10f else .035f), RoundedCornerShape(18.dp))
                        .padding(top = 2.dp, bottom = if (stacked) 6.dp else 2.dp, end = rowEnd)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(gripWidth), contentAlignment = Alignment.Center) {
                                DragGrip(label, drag, i, draft.lastIndex, { from, to ->
                                    // A keyed LazyColumn follows the old first item when it moves.
                                    // Hold the viewport still or a stationary finger can swap twice.
                                    val first = scroll.firstVisibleItemIndex
                                    if (first == from || first == to)
                                        scroll.requestScrollToItem(first, scroll.firstVisibleItemScrollOffset)
                                    draft = draft.moved(from, to)
                                })
                            }
                            Text(label, Modifier.weight(1f).padding(end = titleGap), style = titleStyle,
                                color = LocalContentColor.current.copy(alpha = if (slot.enabled) 1f else .65f))
                            if (!stacked) {
                                stepper()
                                Spacer(Modifier.width(switchGap))
                            }
                            WaveSwitch(slot.enabled, { enabled -> update { it.copy(enabled = enabled) } },
                                Modifier.width(switchWidth).heightIn(min = tapSize).semantics { contentDescription = label })
                        }
                        if (stacked) Box(Modifier.padding(start = inset)) { stepper() }
                    }
                }
                // Keep slot indices aligned with LazyList indices for long-press reorder.
                if (scrollHint) item { hint() }
                if (scrollActions) item { actions() }
            }
            if (!scrollActions) actions()
        }
    }
}

@Composable private fun HomeStepper(
    slot: Slot, label: String, style: TextStyle, countWidth: Dp, adjust: (Int) -> Unit
) {
    val ink = LocalContentColor.current
    Box(contentAlignment = Alignment.Center) {
        // One inset glass contour; the actual minus and plus targets are each a full 48 dp.
        Spacer(Modifier.matchParentSize().padding(vertical = 4.dp)
            .background(ink.copy(alpha = if (slot.enabled) .065f else .035f), CircleShape)
            .actionGlass(CircleShape, intensity = if (slot.enabled) .66f else .24f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            HomeStepButton(slot, label, -1, adjust)
            Text(slot.count.toString(), Modifier.width(countWidth).padding(vertical = 7.dp),
                style = style, textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
                color = ink.copy(alpha = if (slot.enabled) 1f else .55f))
            HomeStepButton(slot, label, 1, adjust)
        }
    }
}

@Composable private fun HomeStepButton(slot: Slot, label: String, delta: Int, adjust: (Int) -> Unit) {
    val touch = LocalTouch.current
    val space = if (language().current == Language.EN) " " else ""
    val description = displayLabel(if (delta < 0) "减少" else "增加") + space + label
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    IconButton({
        touch.play(TouchCue.Tick)
        adjust(delta)
    }, Modifier.size(tapSize).semantics { stateDescription = "${slot.count} / ${slot.block.limit}" },
        enabled = slot.canStep(delta), interactionSource = source) {
        // The enclosing settings panel suppresses Material ripples. Highlight only the pressed end.
        Box(Modifier.size(32.dp).background(Accent.copy(alpha = if (pressed) .22f else 0f), CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(if (delta < 0) Icons.Outlined.Remove else Icons.Outlined.Add, description, Modifier.size(19.dp))
        }
    }
}
