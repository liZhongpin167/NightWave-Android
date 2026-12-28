package io.github.lizhongpin167.nightwave.ui

import okhttp3.HttpUrl.Companion.toHttpUrl

internal val github = UpdateSource(
    "https://github.com/liZhongpin167/NightWave-Android/releases".toHttpUrl(),
    "https://api.github.com/repos/liZhongpin167/NightWave-Android/releases?per_page=30&page=1".toHttpUrl()
)

internal val updateSources = listOf(github)
