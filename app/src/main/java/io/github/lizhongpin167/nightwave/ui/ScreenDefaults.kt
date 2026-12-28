package io.github.lizhongpin167.nightwave.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val LocalLibraryBottomPadding = compositionLocalOf { 0.dp }

internal val Glass: Color
    @Composable get() = MaterialTheme.colorScheme.surface.copy(alpha = .78f)
internal val Accent: Color
    @Composable get() = MaterialTheme.colorScheme.primary
fun clock(ms: Long): String = "%d:%02d".format(ms.coerceAtLeast(0) / 60000, ms.coerceAtLeast(0) / 1000 % 60)
