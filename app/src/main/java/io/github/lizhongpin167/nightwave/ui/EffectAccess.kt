package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.data.Appearance

// Stable route keys, not translated text. Both browser hosts own the toolbar and back gesture.
internal const val SOUND_ROUTE = "播放衔接与音效"
internal const val LIKE_SYNC_ROUTE = "同步喜欢的歌曲"
internal const val MIGRATION_ROUTE = "迁移已有收藏"
internal const val CACHE_DOWNLOAD_ROUTE = "播放缓存与下载"
internal val managementPages = setOf(SOUND_ROUTE, LIKE_SYNC_ROUTE, MIGRATION_ROUTE)

internal fun managementParent(route: String, root: String = "") =
    if (route == MIGRATION_ROUTE) LIKE_SYNC_ROUTE else root

@Composable internal fun EffectsEntry(open: () -> Unit) {
    Entry(Icons.Outlined.GraphicEq, SOUND_ROUTE, action = open)
}

@Composable internal fun EffectsPage(appearance: Appearance, save: (Appearance) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 12.dp)) {
        PlaybackEffects(appearance, showTitle = false, save = save)
        Spacer(Modifier.height(24.dp + LocalLibraryBottomPadding.current))
    }
}

@Composable internal fun ManagementPage(
    route: String, appearance: Appearance, open: (String) -> Unit, back: () -> Unit,
    saveEffects: (Appearance) -> Unit
) {
    when (route) {
        SOUND_ROUTE -> EffectsPage(appearance, saveEffects)
        LIKE_SYNC_ROUTE -> LikeSyncPage { open(MIGRATION_ROUTE) }
        MIGRATION_ROUTE -> MigrationPage(back)
    }
}
