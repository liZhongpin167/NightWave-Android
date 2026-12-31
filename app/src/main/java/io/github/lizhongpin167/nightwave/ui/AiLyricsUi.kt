package io.github.lizhongpin167.nightwave.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.TagStatus
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LyricResult
import io.github.lizhongpin167.nightwave.lyrics.ai.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable private fun rememberAiLyrics(): AiLyrics {
    val context = LocalContext.current.applicationContext
    return remember(context) { AiLyrics.get(context) }
}

// No response bodies, credentials or exception text in user-visible notices.
private suspend inline fun aiFailure(action: () -> Unit): Int? = try {
    action()
    null
} catch (cancel: CancellationException) {
    throw cancel
} catch (failure: AiException) {
    when (failure.reason) {
        AiError.CONFIG -> R.string.ai20_config
        AiError.KEY -> R.string.ai20_key_needed
        AiError.DISABLED -> R.string.ai20_disabled
        AiError.EMPTY -> R.string.ai20_empty
        AiError.LIMIT -> R.string.ai20_limit
        AiError.ACCOUNT -> R.string.ai20_account
        AiError.AUTH -> R.string.ai20_auth
        AiError.QUOTA -> R.string.ai20_quota
        AiError.RATE -> R.string.ai20_rate
        AiError.NETWORK -> R.string.ai20_network
        AiError.RESPONSE -> R.string.ai20_response
        AiError.TRUNCATED -> R.string.ai_cut_off
        AiError.ROW_MISMATCH -> R.string.ai_row_mismatch
        AiError.STORAGE -> R.string.ai20_storage
        AiError.STALE -> R.string.ai20_stale
        AiError.BUSY -> R.string.ai20_busy
    }
} catch (_: Exception) {
    R.string.ai20_failed
}

@Composable private fun AiNotice(id: Int) {
    Text(word(id), Modifier.padding(vertical = 4.dp),
        fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun ConfirmRemoval(title: Int, detail: Int, close: () -> Unit, remove: () -> Unit) {
    VoyageDialog(onDismissRequest = close, title = { Text(word(title)) },
        text = { Text(word(detail), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { WaveTextButton(remove) { Text(word(R.string.remove), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { WaveTextButton(close) { Text(word(R.string.cancel)) } })
}

internal fun AiSettings.draftForNewService() = AiSettings(
    profileId = java.util.UUID.randomUUID().toString(), enabled = enabled, endpoint = "", model = "", language = language)

internal fun AiSettings.serviceLabel() = name.trim().ifEmpty { endpoint.toHttpUrlOrNull()?.host.orEmpty() }

@Composable private fun AiProfiles(profiles: List<AiSettings>, saved: AiSettings, busy: Boolean, error: Int?,
    close: () -> Unit, add: () -> Unit, edit: (AiSettings) -> Unit, select: (AiSettings) -> Unit, delete: (AiSettings) -> Unit) {
    var query by remember { mutableStateOf("") }
    val rows = remember(profiles, query) {
        val term = query.trim()
        profiles.filter { it.name.contains(term, true) || it.endpoint.contains(term, true) || it.model.contains(term, true) }
    }
    VoyageDialog(onDismissRequest = close, title = { Text(word(R.string.ai22_profiles)) }, denseGlass = true,
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (profiles.size > 6 || query.isNotEmpty()) LinkField(query, { query = it },
                    word(R.string.ai22_search_profiles), Icons.Outlined.Search, done = {})
                if (rows.isEmpty()) AiNotice(R.string.ai22_profiles_empty)
                else LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(rows.size, key = { rows[it].profileId }) { i ->
                        val profile = rows[i]
                        val active = saved.profileId == profile.profileId
                        val label = profile.serviceLabel()
                        if (i > 0) Rule()
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).waveClick { if (!busy) select(profile) }
                                .padding(vertical = 6.dp, horizontal = 3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (active) {
                                        Icon(Icons.Outlined.Check, word(R.string.ai22_selected),
                                            Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                }
                                Text(profile.endpoint, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text(profile.model + " · " + profile.language,
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            WaveIconButton({ edit(profile) }, enabled = !busy, quiet = true) {
                                Icon(Icons.Outlined.Edit, word(R.string.edit) + " · " + label)
                            }
                            WaveIconButton({ delete(profile) }, enabled = !busy, quiet = true) {
                                Icon(Icons.Outlined.DeleteOutline, word(R.string.remove) + " · " + label)
                            }
                        }
                    }
                }
                AiFeedback(error, null)
            }
        }, confirmButton = {
            WaveTextButton(add, enabled = !busy && profiles.size < 100) { Text(word(R.string.ai22_add_profile)) }
        }, dismissButton = { WaveTextButton(close, enabled = !busy) { Text(word(R.string.cancel)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AiLyricsPreferences() {
    val ai = rememberAiLyrics()
    val layers = rememberLyricDisplay()
    val app = LocalContext.current.applicationContext as NightWaveApp
    val tagResult by app.deferredTags.lastResult.collectAsState()
    val saved by ai.settings.collectAsState()
    val profiles by ai.savedProfiles.collectAsState()
    var choosing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<AiSettings?>(null) }
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<AiSettings?>(null) }
    var confirm by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun update(success: Int?, onDone: () -> Unit = {}, task: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        error = null
        scope.launch {
            try {
                error = aiFailure { task() }
                if (error == null) { notice = success; onDone() }
            } finally { busy = false }
        }
    }

    fun addService() {
        if (busy || profiles.size >= 100) return
        choosing = false
        editing = if (profiles.isEmpty()) saved else saved.draftForNewService()
    }

    var askEnable by remember(saved) { mutableStateOf(false) }
    if (askEnable && !saved.enabled) VoyageDialog(
        onDismissRequest = { askEnable = false }, denseGlass = true,
        title = { Text(word(R.string.ai_auto_title)) },
        text = { Text(word(R.string.ai_auto_body), Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = { WaveTextButton({ askEnable = false }) { Text(word(R.string.cancel)) } },
        confirmButton = {
            NightButton({
                if (askEnable && !busy && ai.settings.value === saved) {
                    askEnable = false
                    val next = saved.copy(enabled = true)
                    if (!saved.hasKey) editing = next else update(null) { ai.save(next) }
                }
            }, enabled = !busy, modifier = Modifier.testTag("ai-auto-confirm")) { Text(word(R.string.ai_auto_ok)) }
        })
    PreferenceGroup(word(R.string.ai20_title)) {
        Option(word(R.string.ai20_enable), saved.enabled) { enable ->
            if (!busy) {
                if (enable) askEnable = true
                else update(null) { ai.save(saved.copy(enabled = false)) }
            }
        }
        if (saved.enabled && !layers.translation) AiNotice(R.string.ai_wait_display)
        Rule()
        LyricWriteOption(layers)
        AiNotice(R.string.ai_write_hint)
        if (layers.writeTags) tagResult?.let {
            AiNotice(when (it) {
                TagStatus.SKIP -> R.string.ai_write_skip
                TagStatus.SAVED -> R.string.ai_write_saved
                TagStatus.PERMISSION -> R.string.ai_write_permission
                TagStatus.ERROR -> R.string.ai_write_failed
                TagStatus.RESTORE -> R.string.ai_write_restore
                TagStatus.RESCAN -> R.string.ai_write_rescan
            })
        }
        LyricBackupSettings()
        Rule()
        Entry(Icons.Outlined.Translate, word(R.string.ai20_service),
            if (profiles.isEmpty()) word(R.string.ai20_setup) else saved.serviceLabel() + " · " + saved.model) {
            if (!busy) editing = saved
        }
        if (profiles.isNotEmpty()) {
            Rule()
            Entry(Icons.AutoMirrored.Outlined.ViewList, word(R.string.ai22_profiles), profiles.size.toString()) {
                if (!busy) { error = null; notice = null; choosing = true }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            WaveTextButton(::addService, enabled = !busy && profiles.size < 100) {
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                Text(word(R.string.ai22_add_profile))
            }
            if (saved.hasKey) WaveTextButton({ confirm = R.string.ai20_forget }, enabled = !busy) {
                Text(word(R.string.ai20_forget))
            }
            WaveTextButton({ confirm = R.string.ai20_clear }, enabled = !busy) { Text(word(R.string.ai20_clear)) }
        }
        AiFeedback(error, notice)
    }
    if (choosing && profiles.isNotEmpty()) {
        fun editProfile(profile: AiSettings) {
            choosing = false
            editing = profile.copy(enabled = saved.enabled)
        }
        AiProfiles(profiles, saved, busy, error, close = { if (!busy) choosing = false },
            add = ::addService, edit = ::editProfile, select = { profile ->
                when {
                    !profile.hasKey -> editProfile(profile)
                    profile.profileId == saved.profileId -> choosing = false
                    else -> update(R.string.ai22_switched, { choosing = false }) { ai.activate(profile.profileId) }
                }
            }, delete = { removing = it })
    }
    removing?.let { profile ->
        val active = saved.profileId == profile.profileId
        VoyageDialog(onDismissRequest = { removing = null }, title = { Text(word(R.string.ai22_delete_service)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(profile.serviceLabel(), style = MaterialTheme.typography.titleMedium)
                    Text(profile.endpoint)
                    Text(profile.model + " · " + profile.language)
                    AiNotice(if (active) R.string.ai22_remove_active else R.string.ai22_remove_service)
                }
            }, confirmButton = {
                WaveTextButton({
                    removing = null
                    update(R.string.ai22_removed_service, { if (ai.savedProfiles.value.isEmpty()) choosing = false }) {
                        ai.deleteProfile(profile.profileId)
                    }
                }, enabled = !busy) { Text(word(R.string.remove), color = MaterialTheme.colorScheme.error) }
            }, dismissButton = { WaveTextButton({ removing = null }) { Text(word(R.string.cancel)) } })
    }
    editing?.let { initial ->
        AiServiceEditor(ai, initial, selectOnSave = initial.profileId != saved.profileId, close = { editing = null }, saved = {
            editing = null
            error = null
            notice = R.string.ai20_saved
        })
    }
    confirm?.let { title ->
        val forget = title == R.string.ai20_forget
        ConfirmRemoval(title, if (forget) R.string.ai20_forget_detail else R.string.ai20_clear_detail,
            close = { confirm = null }) {
            confirm = null
            if (forget) update(R.string.ai20_forgotten) { ai.forgetKey() }
            else update(R.string.ai20_cleared) { ai.clear() }
        }
    }
}

// A hand-entered key stays in memory in this dialog. A stored key never enters the field.
// Changing endpoints revokes consent for every authenticated action, not just saving.
internal class AiServiceDraft(private val initial: AiSettings) {
    var settings by mutableStateOf(initial)
        private set
    private var supplied by mutableStateOf("")
    private var suppliedAt by mutableStateOf("")
    private var approved by mutableStateOf<String?>(null)
    private var request = 0L
    var pasteRevision by mutableIntStateOf(0)
        private set
    var secret: String
        get() = if (initial.hasKey && destination == initial.endpoint && suppliedAt != destination) "" else supplied
        set(value) {
            supplied = value
            suppliedAt = settings.endpoint.trim()
            approved = null
            invalidateLookup()
        }
    private val destination get() = settings.endpoint.trim()
    private val keyOrigin get() = if (secret.isNotBlank()) suppliedAt else initial.endpoint.takeIf { initial.hasKey }
    val pendingKey get() = keyOrigin?.let { it != destination && approved != destination } == true
    val reuseKey get() = initial.hasKey && secret.isBlank() && !pendingKey
    val normalized get() = settings.copy(endpoint = destination, name = settings.name.trim(),
        model = settings.model.trim(), language = settings.language.trim(), hasKey = reuseKey,
        reuseFrom = initial.endpoint.takeIf { reuseKey && destination != it && approved == destination })

    fun validAddress() = AiLyrics.valid(normalized.copy(name = "", model = "test", language = "en"))
    private fun validName() = AiLyrics.valid(AiSettings(name = settings.name))
    fun approve(target: String) {
        if (target == destination && validAddress() && pendingKey) { approved = target; pasteRevision++ }
    }

    fun edit(next: AiSettings) {
        if (next.profileId != initial.profileId) return
        invalidateLookup()
        if (next.endpoint != settings.endpoint) approved = null
        settings = next
    }

    fun paste(text: CharSequence?): Boolean {
        if (text == null || text.length > 4100) return false
        val key = text.toString().trim { it.isWhitespace() || it == '\uFEFF' || it == '\u200B' }
        if (key.length !in 1..4096 || key.any { it.code !in 33..126 }) return false
        secret = key
        // Reset LinkField's eye toggle, including when the same value is pasted.
        pasteRevision++
        return true
    }

    fun lookupProblem(): Int? = when {
        !validName() -> R.string.ai22_bad_name
        !validAddress() -> R.string.ai22_bad_url
        pendingKey -> R.string.ai22_key_pending
        !reuseKey && secret.isBlank() -> R.string.ai20_key_needed
        else -> null
    }
    fun beginLookup(): Long = ++request
    fun invalidateLookup() { request++ }
    fun accepts(ticket: Long) = request == ticket

    // Use the transport's own validation rather than maintaining a second set of URL rules.
    fun problem(): Int? {
        val config = normalized
        if (!validName()) return R.string.ai22_bad_name
        if (!AiLyrics.valid(config)) return when {
            !AiLyrics.valid(config.copy(model = "test", language = "en")) -> R.string.ai22_bad_url
            !AiLyrics.valid(config.copy(language = "en")) -> R.string.ai22_bad_model
            else -> R.string.ai22_bad_language
        }
        return when {
            pendingKey -> R.string.ai22_key_pending
            !reuseKey && secret.isBlank() -> R.string.ai20_key_needed
            else -> null
        }
    }
}

// Only invoked from the paste action. Never resolve URIs or ask another app for clipboard content.
private fun pastedText(context: Context): CharSequence? = try {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
    // Some clipboard providers attach an HTML MIME label even when plain text is
    // already supplied. Never coerce a URI, intent or raw HTML into a credential.
    val item = clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)
    item?.takeIf { it.uri == null && it.intent == null }?.text
} catch (_: RuntimeException) { null }

// A password field can force the vendor's secure IME, disabling clipboard access.
// The default row has no editable / focusable text. Read only on an explicit tap.
@Composable internal fun AiKeyInput(
    draft: AiServiceDraft, enabled: Boolean, invalid: Boolean, edited: () -> Unit,
    onPaste: () -> Unit
) {
    val focus = LocalFocusManager.current
    var manual by remember(draft, draft.settings.endpoint, draft.pasteRevision) { mutableStateOf(false) }
    val paste = {
        focus.clearFocus()
        manual = false
        onPaste()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (manual) {
            val requester = remember { FocusRequester() }
            Box(Modifier.weight(1f).focusRequester(requester)) {
                LinkField(if (draft.pendingKey) "" else draft.secret, { edited(); draft.secret = it },
                    word(when {
                        draft.pendingKey -> R.string.ai22_key_held
                        draft.reuseKey -> R.string.ai20_key_saved
                        else -> R.string.ai20_key
                    }), Icons.Outlined.Key, enabled = enabled, secret = true, invalid = invalid)
            }
            LaunchedEffect(requester) { requester.requestFocus() }
            WaveIconButton(paste, Modifier.size(48.dp).testTag("ai-key-paste"), enabled = enabled, quiet = true) {
                Icon(Icons.Outlined.ContentPaste, word(R.string.ai22_paste))
            }
        } else {
            WaveTextButton(paste, Modifier.weight(1f).testTag("ai-key-paste"), enabled = enabled,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                Icon(Icons.Outlined.ContentPaste, null, Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(word(when {
                    draft.pendingKey -> R.string.ai_key_retained_paste
                    draft.secret.isNotBlank() -> R.string.ai_key_entered_paste
                    draft.reuseKey -> R.string.ai_key_saved_paste
                    else -> R.string.ai22_paste
                }), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            WaveIconButton({ focus.clearFocus(); manual = true },
                Modifier.size(48.dp).testTag("ai-key-manual"), enabled = enabled, quiet = true) {
                Icon(Icons.Outlined.Edit, word(R.string.ai_key_manual))
            }
        }
    }
}

@Composable private fun AiModelPicker(ids: List<String>, selected: String, close: () -> Unit, pick: (String) -> Unit) {
    var query by remember(ids) { mutableStateOf("") }
    val rows = remember(ids, query) { ids.filter { it.contains(query.trim(), ignoreCase = true) } }
    VoyageDialog(onDismissRequest = close, denseGlass = true, title = { Text(word(R.string.ai22_pick)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (ids.size > 8) LinkField(query, { query = it }, word(R.string.ai22_filter),
                    Icons.Outlined.Search, done = {})
                if (rows.isEmpty()) AiNotice(R.string.ai22_no_match)
                else LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(rows.size, key = { rows[it] }) { i ->
                        val id = rows[i]
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).waveClick { pick(id) }
                            .padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(id, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            if (selected == id) Icon(Icons.Outlined.Check, word(R.string.ai22_selected),
                                tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }, confirmButton = { WaveTextButton(close) { Text(word(R.string.cancel)) } })
}

@Composable private fun AiFeedback(error: Int?, notice: Int?) {
    val message = error ?: notice ?: return
    val color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (error != null) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle, null,
            Modifier.size(18.dp), tint = color)
        Text(word(message), Modifier.weight(1f), color = color, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AiServiceEditor(ai: AiLyrics, initial: AiSettings, selectOnSave: Boolean, close: () -> Unit, saved: () -> Unit) {
    val draft = remember(initial) { AiServiceDraft(initial) } // deliberately not rememberSaveable
    val value = draft.settings
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var tested by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var modelIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var reuseAt by remember { mutableStateOf<String?>(null) }
    var lookup by remember { mutableStateOf<Job?>(null) }
    val idle = !saving && !testing
    fun cancelLookup() {
        draft.invalidateLookup()
        lookup?.cancel()
        lookup = null
        modelIds = emptyList()
    }
    fun edited() { cancelLookup(); tested = false; error = null; reuseAt = null }
    fun loadModels() {
        if (saving || testing) return
        if (lookup != null) { cancelLookup(); return }
        error = draft.lookupProblem()
        if (error != null) return
        val ticket = draft.beginLookup()
        val config = draft.normalized
        val supplied = draft.secret.trim()
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                var ids = emptyList<String>()
                val problem = aiFailure { ids = ai.models(config, supplied) }
                if (!draft.accepts(ticket)) return@launch
                error = when (problem) {
                    R.string.ai20_config, R.string.ai20_response, R.string.ai20_failed -> R.string.ai22_models_unavailable
                    null -> if (ids.isEmpty()) R.string.ai22_models_empty else null
                    else -> problem
                }
                if (error == null) modelIds = ids.distinct()
            } finally { if (draft.accepts(ticket)) lookup = null }
        }
        lookup = job
        job.start()
    }
    fun submit(test: Boolean) {
        if (saving || testing) return
        val config = draft.normalized
        val secret = draft.secret.trim()
        edited()
        error = draft.problem()
        if (error == null) {
            testing = test
            saving = !test
            scope.launch {
                try {
                    error = aiFailure {
                        if (test) ai.test(config, secret) else ai.save(config, secret)
                    }
                    if (error == null) {
                        if (test) tested = true else { draft.secret = ""; saved() }
                    }
                } finally { saving = false; testing = false }
            }
        }
    }
    val presets = remember { listOf("zh-Hans" to R.string.ai22_zh, "en" to R.string.ai22_en, "ja" to R.string.ai22_ja) }
    VoyageDialog(onDismissRequest = { if (!saving) close() }, denseGlass = true,
        title = { Text(word(R.string.ai20_service)) },
        text = {
            val focus = LocalFocusManager.current
            val context = LocalContext.current
            Column(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    LinkField(value.name, { edited(); draft.edit(value.copy(name = it)) },
                        word(R.string.ai22_profile_name), Icons.AutoMirrored.Outlined.Label, enabled = idle,
                        invalid = error == R.string.ai22_bad_name)
                    LinkField(value.endpoint, { edited(); draft.edit(value.copy(endpoint = it)) },
                        word(R.string.ai20_url), Icons.Outlined.Link, enabled = idle, protocol = "HTTPS",
                        invalid = error == R.string.ai22_bad_url)
                    AiKeyInput(draft, idle, error == R.string.ai20_key_needed || error == R.string.ai20_auth, ::edited) {
                        edited()
                        if (!draft.paste(pastedText(context))) error = R.string.ai22_paste_empty
                    }
                    PortalReveal(draft.pendingKey) {
                        WaveTextButton({
                            focus.clearFocus()
                            edited()
                            if (draft.validAddress()) reuseAt = draft.normalized.endpoint
                            else error = R.string.ai22_bad_url
                        }, enabled = idle, modifier = Modifier.testTag("ai-key-reuse")) {
                            Text(word(R.string.ai22_reuse))
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val wide = maxWidth >= 356.dp
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                LinkField(value.model, { edited(); draft.edit(value.copy(model = it)) },
                                    word(R.string.ai20_model), Icons.Outlined.Memory, enabled = idle,
                                    invalid = error == R.string.ai22_bad_model)
                            }
                            val action = word(if (lookup == null) R.string.ai22_models else R.string.ai22_cancel_models)
                            val press: () -> Unit = { focus.clearFocus(); loadModels() }
                            if (wide) WaveTextButton(press, enabled = idle, modifier = Modifier
                                .widthIn(max = 148.dp).testTag("ai-models")) {
                                Text(action, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            } else WaveIconButton(press, Modifier.size(48.dp).testTag("ai-models"),
                                enabled = idle, quiet = true) {
                                Icon(if (lookup != null) Icons.Outlined.Close else Icons.AutoMirrored.Outlined.ViewList, action)
                            }
                        }
                    }
                    PortalReveal(lookup != null) {
                        AiNotice(R.string.ai22_models_loading)
                    }
                    Rule()
                    LinkField(value.language, { edited(); draft.edit(value.copy(language = it)) },
                        word(R.string.ai20_language), Icons.Outlined.Translate, enabled = idle, done = {},
                        invalid = error == R.string.ai22_bad_language)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        presets.forEach { (code, label) ->
                            val picked = value.language.trim().equals(code, ignoreCase = true)
                            WaveTextButton(selectedGlass = picked, modifier = Modifier.weight(1f).widthIn(min = 74.dp)
                                .semantics { selected = picked }, contentPadding = PaddingValues(horizontal = 5.dp),
                                onClick = {
                                    focus.clearFocus()
                                    edited()
                                    draft.edit(value.copy(language = code))
                                }, enabled = idle) { Text(word(label), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    AiNotice(R.string.ai20_test_hint)
                    WaveTextButton({ focus.clearFocus(); submit(true) }, modifier = Modifier.fillMaxWidth(), enabled = idle) {
                        if (testing && LocalNightMotion.current.enabled) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(word(if (testing) R.string.ai20_testing else R.string.ai20_test))
                    }
                }
                AiFeedback(error, if (tested) R.string.ai20_tested else null)
            }
        },
        confirmButton = {
            NightButton({ submit(false) }, enabled = idle, modifier = Modifier.testTag("ai-service-save")) {
                Text(word(when {
                    saving -> R.string.ai22_saving
                    initial.enabled && !initial.hasKey -> R.string.ai20_save_enable
                    selectOnSave -> R.string.ai22_save_select
                    else -> R.string.save
                }))
            }
        },
        dismissButton = { WaveTextButton(close, enabled = !saving) { Text(word(R.string.cancel)) } })
    if (modelIds.isNotEmpty()) AiModelPicker(modelIds, draft.normalized.model, ::cancelLookup) { selected ->
        if (selected in modelIds) {
            edited()
            draft.edit(draft.settings.copy(model = selected))
        }
    }
    reuseAt?.let { target ->
        VoyageDialog(onDismissRequest = { reuseAt = null }, denseGlass = true,
            title = { Text(word(R.string.ai22_reuse_confirm)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(target, style = MaterialTheme.typography.titleMedium)
                    AiNotice(R.string.ai22_reuse_message)
                }
            }, confirmButton = {
                NightButton({ edited(); draft.approve(target) }) { Text(word(R.string.ai22_reuse_yes)) }
            }, dismissButton = { WaveTextButton({ reuseAt = null }) { Text(word(R.string.cancel)) } })
    }
}

// Only the displayed, settled recording participates. No work for a playlist, outgoing
// cover transition or empty result. Translation never changes the playback source.
@Composable internal fun AiLyricLayer(
    track: Track, result: LyricResult?, options: LyricDisplay, active: Boolean,
    content: @Composable (LyricResult?) -> Unit
) {
    val ai = rememberAiLyrics()
    val settings by ai.settings.collectAsState()
    val revision by ai.revision.collectAsState()
    val visible = options.translation
    val layer = remember(track.id, track.sourceId, track.remoteId, track.metadataKey, track.lyricRevision,
        track.title, track.artist, track.album, track.duration, track.size, track.modified,
        track.path, track.downloadPath, result, revision, settings, visible) {
        mutableStateOf<LyricResult.Found?>(null)
    }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val epoch = revision
    val profile = settings
    val app = LocalContext.current.applicationContext as? NightWaveApp
    var problem by remember(layer) { mutableStateOf<Int?>(null) }
    var loading by remember(layer) { mutableStateOf(false) }
    var details by remember(layer) { mutableStateOf(false) }
    var attempt by remember(layer) { mutableIntStateOf(0) }
    var consumed by remember(layer) { mutableIntStateOf(0) }
    LaunchedEffect(layer, active, resumed, attempt) {
        if (!canStartAutomaticLyrics(active, resumed, visible, profile.enabled, profile.hasKey,
                result is LyricResult.Found, layer.value != null) || result !is LyricResult.Found) return@LaunchedEffect
        val explicit = attempt != consumed
        if (problem != null && !explicit) return@LaunchedEffect
        if (!explicit) kotlinx.coroutines.delay(480)
        if (!options.translation || ai.settings.value !== profile || ai.revision.value != epoch) return@LaunchedEffect
        consumed = attempt
        problem = null
        loading = true
        try {
            problem = aiFailure {
                val translated = ai.automatic(track, result, options.translation, profile, epoch,
                    userRetry = explicit, reportCooling = true)
                if (translated != null && options.translation && ai.settings.value === profile && ai.revision.value == epoch) {
                    layer.value = translated
                }
            }
        } finally { loading = false }
    }

    val translated = layer.value
    Box(Modifier.fillMaxSize()) {
        content(translated ?: result)
        if (active && resumed) {
            val status = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)
            if (loading) CircularProgressIndicator(status.size(18.dp).testTag("lyrics-ai-loading"), strokeWidth = 2.dp)
            else if (problem != null) WaveTextButton({ details = true }, status.testTag("lyrics-ai-error")) {
                Text(word(R.string.ai_failed_details), fontSize = 12.sp)
            }
        }
    }
    if (active && details && problem != null) VoyageDialog(
        onDismissRequest = { details = false }, denseGlass = true,
        title = { Text(word(R.string.ai20_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            problem?.let { Text(word(it)) }
            AiNotice(R.string.ai_retry_charge)
        } },
        dismissButton = { WaveTextButton({ details = false }) { Text(word(R.string.cancel)) } },
        confirmButton = { WaveTextButton({
            details = false
            if (!loading && problem != null && consumed == attempt) attempt++
        }, Modifier.testTag("lyrics-ai-retry")) { Text(word(R.string.qq_retry)) } }
    )
    if (app != null && options.writeTags && visible && profile.enabled && active &&
        translated != null && result is LyricResult.Found) {
        val session by app.deferredTags.playback.session.collectAsState()
        LaunchedEffect(layer, session) {
            app.deferredTags.offer(track, result, translated, profile, epoch)
        }
    }
}
