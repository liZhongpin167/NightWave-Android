package io.github.lizhongpin167.nightwave.unified

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Account(val owner: String?, val attempt: Int, val failed: Boolean = false)

@Composable internal fun UnifiedPage(app: NightWaveApp, queue: UnifiedQueue, pad: PaddingValues) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var check by remember { mutableIntStateOf(0) }
    val focus = LocalFocusManager.current
    val catalog = remember(app) { UnifiedCatalog(app) }
    val search = remember(app) { UnifiedSearch(app) }
    val accounts = remember(app, revision) { mutableStateMapOf<Platform, Account>() }
    val likedState = rememberLazyListState()
    val searchState = key(submitted) { rememberLazyListState() }

    // Re-check identities on return without re-fetching unchanged libraries.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { check++ }
    val attempt = check
    val lanes = mutableListOf<UnifiedPageLane>()
    for (platform in unifiedPagePlatforms) {
        LaunchedEffect(app, platform, revision, attempt) {
            accounts[platform] = try {
                withContext(Dispatchers.IO) {
                    Account(app.likeSync.api.owner(platform)?.takeIf { it.isNotBlank() }, attempt)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { Account(null, attempt, failed = true) }
        }
        val owner = accounts[platform]?.owner ?: continue
        // Keep likes when browsing search. An account switch drops both tabs for that source.
        val lane = key(platform, owner, revision) {
            val likes = remember { UnifiedPageLane(platform, owner) }
            val hits = remember(submitted) { UnifiedPageLane(platform, owner, submitted) }
            if (searching) hits.takeIf { submitted.isNotBlank() } else likes
        }
        if (lane != null) lanes.add(lane)
    }
    for (lane in lanes) key(lane) {
        if (lane.loading) LaunchedEffect(lane) { lane.load(catalog, search) }
    }
    // A partial account snapshot is not evidence of a logout. Hide, but do not
    // clear, a queue until *all* identities were checked during this resume.
    val rechecking = accounts.values.any { it.attempt != attempt }
    val verified = !rechecking && accounts.size == unifiedPagePlatforms.size && accounts.values.none { it.failed }
    val owners = if (verified) accounts.mapValues { it.value.owner } else null
    LaunchedEffect(queue, owners) {
        if (owners != null) queue.validateAccounts(owners)
    }

    Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 1024.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (tab in listOf(false, true)) {
                        val active = searching == tab
                        Text(word(if (tab) R.string.search else R.string.unified13_liked),
                            Modifier.filterPill(active).waveClick {
                                focus.clearFocus()
                                searching = tab
                            }.padding(horizontal = 10.dp, vertical = 10.dp),
                            fontSize = 14.sp, maxLines = 1,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current)
                    }
                }
                PriorityPicker(queue, accounts)
                WaveIconButton({ focus.clearFocus(); revision++ }, quiet = true) {
                    Icon(Icons.Outlined.Refresh, word(R.string.s_refresh))
                }
            }
            NightSearchReveal(searching) { field ->
                SearchBox(field, input, { text ->
                    if (!searching) return@SearchBox
                    input = text.take(120).dropLastWhile { it.isHighSurrogate() }
                    if (input.trim() != submitted) submitted = ""
                }) {
                    if (searching && input.isNotBlank()) {
                        focus.clearFocus(force = true)
                        input = input.trim()
                        submitted = input
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                // A result set must never remain actionable under a different term or account.
                key(lanes, searching, revision) {
                    val parts = lanes.map { it.slice }
                    val rows by produceState<UnifiedPageRows?>(null, parts) {
                        value = joinUnifiedPage(lanes.associate { it.platform to it.owner }, parts)
                    }
                    // Do not temporarily attach a remembered, scrolled list to a header
                    // with zero songs while returning from the other tab.
                    val ready = rows
                    if (rechecking || ready == null || parts.indices.any { parts[it].rows.size < ready.parts[it].rows.size }) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        val groups = ready.groups
                        val checking = accounts.size < unifiedPagePlatforms.size
                        val waiting = checking || lanes.any { it.loading } || ready.parts != parts
                        val more = lanes.filter { !it.loading && it.issue == null && it.slice.next != null }
                        val idleSearch = searching && submitted.isBlank()
                        LazyColumn(Modifier.fillMaxSize(), state = if (searching) searchState else likedState,
                            contentPadding = PaddingValues(bottom = 14.dp)) {
                            item {
                                AccountsLine(accounts, lanes, waiting) { check++ }
                                val skipped = ready.skipped
                                if (skipped > 0) Hint(language().res.getString(R.string.unified13_skipped, skipped))
                                when {
                                    accounts.values.none { it.owner != null } -> {
                                        if (!checking && accounts.values.none { it.failed }) Hint(word(R.string.unified13_login))
                                    }
                                    idleSearch -> Hint(word(R.string.unified13_submit))
                                    groups.isNotEmpty() -> PlayHeading(groups, queue)
                                    !waiting && lanes.any { it.issue == null } && more.isEmpty() ->
                                        Hint(word(if (searching) R.string.s_no_matches else R.string.unified13_empty))
                                }
                            }
                            itemsIndexed(groups, key = { _, group -> group.sources.first().unifiedRowId }) { index, group ->
                                UnifiedPageSong(group, queue) { source -> queue.play(groups, index, source) }
                            }
                            if (more.isNotEmpty()) item {
                                WaveTextButton({ more.forEach { it.request() } }, Modifier.fillMaxWidth()) {
                                    Text(word(R.string.more))
                                }
                            }
                        }
                    }
                }
            }
            if (owners != null && queue.matchesAccounts(owners)) UnifiedQueueBar(queue)
        }
    }
}

@Composable private fun SearchBox(modifier: Modifier, input: String, type: (String) -> Unit, submit: () -> Unit) {
    OutlinedTextField(input, type, modifier.fillMaxWidth().padding(vertical = 4.dp),
        singleLine = true, shape = RoundedCornerShape(22.dp),
        placeholder = {
            Text(word(R.string.unified13_prompt), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = {
            WaveFieldAction(submit, enabled = input.isNotBlank()) {
                Icon(Icons.Outlined.Search, word(R.string.search))
            }
        },
        trailingIcon = {
            if (input.isNotEmpty()) WaveFieldAction({ type("") }) {
                Icon(Icons.Outlined.Close, word(R.string.qq_search_clear))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }))
}

@Composable private fun PriorityPicker(queue: UnifiedQueue, accounts: Map<Platform, Account>) {
    var open by remember { mutableStateOf(false) }
    val choices = unifiedPagePlatforms.filter { accounts[it]?.owner != null }
    val preferred = queue.preferred?.takeIf { it in choices }
    Box {
        WaveTextButton({ open = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(preferred?.let { pagePlatform(it) } ?: word(R.string.unified13_auto),
                Modifier.widthIn(max = 76.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MenuArrow(open)
        }
        WaveMenu(open, { open = false }) {
            Text(word(R.string.unified13_priority), Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                fontWeight = FontWeight.Bold)
            MenuChoice({ Text(word(R.string.unified13_auto)) },
                { queue.preferred = null; open = false }, checked = preferred == null)
            for (platform in choices) {
                MenuChoice({ Text(pagePlatform(platform)) },
                    { queue.preferred = platform; open = false }, checked = preferred == platform)
            }
            Text(word(R.string.unified13_priority_hint), Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun AccountsLine(
    accounts: Map<Platform, Account>, lanes: List<UnifiedPageLane>, waiting: Boolean, check: () -> Unit
) {
    val active = unifiedPagePlatforms.filter { accounts[it]?.owner != null }
    if (active.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (platform in active) {
                val lane = lanes.firstOrNull { it.platform == platform }
                val status = when {
                    lane == null -> ""
                    lane.loading -> " …"
                    lane.issue != null -> " !"
                    else -> " · " + lane.slice.rows.size
                }
                Text(pagePlatform(platform) + status, color = if (lane?.loading == true) Accent
                    else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
    if (waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
    for (platform in unifiedPagePlatforms) {
        val lane = lanes.firstOrNull { it.platform == platform }
        val error = if (accounts[platform]?.failed == true) R.string.unified13_failed else lane?.issue
        if (error == null) continue
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(pagePlatform(platform) + " · " + word(error), Modifier.weight(1f), fontSize = 13.sp)
            WaveTextButton({ check(); lane?.request() }) { Text(word(R.string.s_retry)) }
        }
    }
}

@Composable private fun PlayHeading(groups: List<UnifiedGroup>, queue: UnifiedQueue) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WaveTextButton({ queue.play(groups, 0) }) {
            Text(word(R.string.s_play_all))
        }
        Text(quantityLabel(R.plurals.song_count, groups.size), Modifier.weight(1f).padding(start = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        WaveIconButton({ queue.play(groups.shuffled(), 0) }, quiet = true) {
            Icon(WaveIcons.Shuffle, word(R.string.s_shuffle))
        }
    }
}

@Composable private fun Hint(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 12.dp),
        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
