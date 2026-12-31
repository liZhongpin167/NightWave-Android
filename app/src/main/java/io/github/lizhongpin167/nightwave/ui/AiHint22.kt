package io.github.lizhongpin167.nightwave.ui

// Playback progress, transitions and back-stack copies are not translation triggers.
internal fun canStartAutomaticLyrics(
    active: Boolean, resumed: Boolean, showTranslations: Boolean, optedIn: Boolean, hasKey: Boolean,
    found: Boolean, alreadyTranslated: Boolean
): Boolean = active && resumed && showTranslations && optedIn && hasKey && found && !alreadyTranslated
