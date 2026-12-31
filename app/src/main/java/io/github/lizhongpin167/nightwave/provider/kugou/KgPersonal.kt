package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

@Composable internal fun KgMethods(vm: KgAccount) {
    val fit = Modifier.fillMaxWidth().heightIn(min = 50.dp)
    if (vm.notice != 0) Text(word(vm.notice), textAlign = TextAlign.Center, lineHeight = 21.sp)
    when (vm.step) {
        KgStep.START -> {
            Text(word(R.string.kg_login_hint), textAlign = TextAlign.Center, lineHeight = 21.sp,
                color = LocalContentColor.current.copy(alpha = .78f))
            NightButton(vm::scan, fit) {
                Icon(Icons.Outlined.QrCode2, null); Spacer(Modifier.width(10.dp))
                Text(word(R.string.kg_qr))
            }
            NightButton(vm::sms, fit, tonal = true) {
                Icon(Icons.Outlined.Smartphone, null); Spacer(Modifier.width(10.dp))
                Text(word(R.string.kg_sms))
            }
        }
        KgStep.QR -> {
            val image = vm.qr
            if (image != null) Image(remember(image) { image.asImageBitmap() }, word(R.string.kg_qr),
                Modifier.sizeIn(maxWidth = 224.dp).fillMaxWidth().aspectRatio(1f)
                    .background(Color.White, RoundedCornerShape(14.dp)).padding(8.dp))
            else if (vm.busy) CircularProgressIndicator(Modifier.size(34.dp))
            else NightButton(vm::scan, fit) { Text(word(R.string.kg_new_code)) }
        }
        KgStep.SMS -> {
            var country by remember { mutableStateOf("86") }
            var phone by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            val numeric = KeyboardOptions(keyboardType = KeyboardType.Phone)
            val editing = !vm.busy && !vm.canVerify
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(country, { country = it.filter(Char::isDigit).take(4) },
                    Modifier.width(94.dp), enabled = editing, singleLine = true, keyboardOptions = numeric,
                    label = { Text(word(R.string.kg_country)) }, prefix = { Text("+") })
                OutlinedTextField(phone, { phone = it.filter(Char::isDigit).take(15) },
                    Modifier.weight(1f), enabled = editing, singleLine = true, keyboardOptions = numeric,
                    label = { Text(word(R.string.kg_phone)) })
            }
            if (vm.canVerify) OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) },
                Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                label = { Text(word(R.string.kg_code)) })
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            NightButton({ code = ""; vm.send(phone, country) }, fit, tonal = vm.canVerify,
                enabled = !vm.busy && vm.countdown == 0 && country.isNotBlank() && phone.length >= 6) {
                Text(word(R.string.kg_send) + if (vm.countdown > 0) " (${vm.countdown}s)" else "")
            }
            if (vm.canVerify) NightButton({ vm.verify(code); code = "" }, fit, enabled = code.length >= 4 && !vm.busy) {
                Text(word(R.string.kg_account))
            }
        }
    }
    if (vm.step != KgStep.START) WaveTextButton(vm::dismiss) { Text(word(R.string.cancel)) }
}

@Composable private fun kgAccountLabel(vm: KgAccount): String {
    val status = word(when (vm.member) {
        null -> if (vm.loading) R.string.kg_checking else R.string.kg_unknown
        true -> R.string.kg_member
        false -> R.string.kg_regular
    })
    return word(R.string.kg_title) + " · " + status
}

@Composable internal fun KgHeading(vm: KgAccount, greet: Boolean, modifier: Modifier) {
    val profile = vm.profile ?: return
    HomeIdentity(profile.displayName, profile.avatarUrl, greet, modifier, "kugou:native")
}

@Composable internal fun KgIdentity(vm: KgAccount) {
    val profile = vm.profile ?: return
    var confirm by remember { mutableStateOf(false) }
    Panel {
        AccountSummary("kugou:native", profile.displayName, profile.avatarUrl, kgAccountLabel(vm))
        if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 10.dp))
        else {
            vm.accountIssue?.let { issue ->
                Text(word(issue.label), Modifier.padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 14.sp)
            }
            Rule()
            if (vm.migrating) io.github.lizhongpin167.nightwave.provider.SourceNote(word(R.string.kg21_wait))
            else Entry(Icons.Outlined.Refresh, word(R.string.kg_refresh_profile), action = vm::refreshProfile)
        }
        Rule()
        Entry(Icons.AutoMirrored.Outlined.Logout, word(R.string.kg_logout)) { confirm = true }
    }
    if (confirm) VoyageDialog(onDismissRequest = { confirm = false },
        title = { Text(word(R.string.kg_logout)) }, text = { Text(word(R.string.kg_logout_hint)) },
        confirmButton = { WaveTextButton({ confirm = false; vm.logout() }) { Text(word(R.string.kg_logout)) } },
        dismissButton = { WaveTextButton({ confirm = false }) { Text(word(R.string.cancel)) } })
}

internal fun kgShowHeading(part: SourceLibrarySection, count: Int, failed: Boolean) =
    part != SourceLibrarySection.FAVORITE_TRACKS || failed || count != 1

internal typealias KgPlay = (List<SourceTrackDetails?>, Int) -> Unit

@Composable internal fun KgArtwork(url: String, albumId: String, artist: Boolean = false, size: Int = 46) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as io.github.lizhongpin167.nightwave.NightWaveApp
    val art by produceState(url, url, albumId) {
        value = url
        if (url.isBlank() && albumId.isNotBlank()) value = app.kugou.cover(albumId)
    }
    val tile = Modifier.size(size.dp).clip(if (artist) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(12.dp))
    if (art.isNotBlank()) Cover(art, tile, error = androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Outlined.MusicNote))
    else Icon(if (artist) Icons.Outlined.Person else Icons.Outlined.MusicNote, null, tile.padding(12.dp), tint = Accent)
}
