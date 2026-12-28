package io.github.lizhongpin167.nightwave.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.lizhongpin167.nightwave.MainActivity

/** Both playback sessions return to the existing singleTask activity, without replaying a shared URL. */
internal fun Context.playbackActivity(): PendingIntent = PendingIntent.getActivity(
    this, 0, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER),
    PendingIntent.FLAG_IMMUTABLE
)
