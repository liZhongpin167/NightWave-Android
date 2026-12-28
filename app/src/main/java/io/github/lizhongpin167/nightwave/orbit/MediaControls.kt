package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.Playing

/** Compact actions and system playback state share the same renderer capabilities. */
internal fun Playing?.localMediaButtons(): List<String> {
    if (this == null || remoteLabel != null || standbyLabel != null) return emptyList()
    return buildList {
        if (capabilities.canPrevious) add("previous")
        if (capabilities.canToggle) add(if (playing) "pause" else "play")
        if (capabilities.canNext) add("next")
    }
}
