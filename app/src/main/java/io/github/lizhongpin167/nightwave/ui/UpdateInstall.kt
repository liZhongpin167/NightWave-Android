package io.github.lizhongpin167.nightwave.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.lizhongpin167.nightwave.R
import java.io.File

class UpdateApkProvider : FileProvider()

internal enum class InstallStep { UNAVAILABLE, SETTINGS, DENIED, INSTALL }

internal fun installStep(available: Boolean, allowed: Boolean, returning: Boolean) = when {
    !available -> InstallStep.UNAVAILABLE
    allowed -> InstallStep.INSTALL
    returning -> InstallStep.DENIED
    else -> InstallStep.SETTINGS
}

@Composable
internal fun InstallUpdateButton(apk: File) {
    val context = LocalContext.current
    var message by remember(apk) { mutableIntStateOf(0) }
    var waiting by rememberSaveable(apk.name) { mutableStateOf(false) }

    fun proceed(returning: Boolean, ask: (Intent) -> Unit) {
        message = 0
        try {
            when (installStep(apk.isFile, context.packageManager.canRequestPackageInstalls(), returning)) {
                InstallStep.UNAVAILABLE -> message = R.string.up_install_failed
                InstallStep.DENIED -> message = R.string.up_denied
                InstallStep.SETTINGS -> {
                    waiting = true
                    ask(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", context.packageName, null)))
                }
                InstallStep.INSTALL -> {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".updateapk", apk)
                    context.startActivity(Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
            }
        } catch (_: RuntimeException) {
            waiting = false
            message = R.string.up_install_failed
        }
    }

    // Do not launch from ON_RESUME or trust the settings activity result code.
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (waiting) {
            waiting = false
            proceed(returning = true) {}
        }
    }
    if (message != 0) Text(word(message), color = Accent)
    NightButton({ proceed(returning = false) { settings.launch(it) } },
        Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !waiting) {
        Text(word(R.string.up_install))
    }
}
