package io.github.lizhongpin167.nightwave.ui

import android.content.ContentValues
import androidx.compose.ui.platform.LocalFocusManager
import com.lladlam.melox.core.provider.qqmusic.PhoneTipSource
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.*

@Composable internal fun QqMethods(vm: QqLibrary, mint: Color) {
    val tablet = LocalTablet.current
    val button = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val mobile: @Composable () -> Unit = {
        NightButton(vm::phonePage, button, tonal = tablet, accent = if (tablet) Accent else mint) {
            Icon(Icons.Outlined.Smartphone, null)
            Spacer(Modifier.width(10.dp))
            Text(word(R.string.qq_phone), textAlign = TextAlign.Center)
        }
    }
    if (!tablet) mobile()
    NightButton({ vm.begin(false) }, button, tonal = !tablet, accent = if (tablet) mint else Accent) {
        Icon(Icons.Outlined.QrCode2, null)
        Spacer(Modifier.width(10.dp))
        Text(word(R.string.qq_qq))
    }
    NightButton({ vm.begin(true) }, button, tonal = true) {
        Icon(Icons.Outlined.QrCode2, null)
        Spacer(Modifier.width(10.dp))
        Text(word(R.string.qq_wx))
    }
    if (tablet) mobile()
}

// This replaces, rather than overlays, the two sensitive fields. The original
// form values live only in the active phone flow and are erased on exit.
@Composable private fun SmsDetails(issue: SmsIssue, status: SmsStatus, close: () -> Unit) {
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus(force = true) }
    Text(word(R.string.qq_report), style = MaterialTheme.typography.titleMedium)
    SmsFailureLabel(issue, status)
    if (issue.problem == SmsProblem.SERVICE) {
        val tip = when {
            issue.tipSource == null -> R.string.qq_report_empty
            issue.hint == null -> R.string.qq_report_private
            else -> R.string.qq_report_matched
        }
        Text(word(tip), textAlign = TextAlign.Center, fontSize = 14.sp, lineHeight = 20.sp)
        val source = when (issue.tipSource) {
            PhoneTipSource.DETAIL -> R.string.qq_report_detail
            PhoneTipSource.SERVICE -> R.string.qq_report_service
            PhoneTipSource.RESPONSE -> R.string.qq_report_response
            null -> null
        }
        if (source != null) Text(word(source), fontSize = 13.sp, textAlign = TextAlign.Center)
        if (!issue.afterCheck && issue.hint == null)
            Text(word(R.string.qq_report_no_link), textAlign = TextAlign.Center, fontSize = 13.sp)
    }
    if (issue.afterCheck) Text(word(R.string.qq_report_after_check), textAlign = TextAlign.Center, fontSize = 13.sp)
    PhoneEnvironment()
    WaveTextButton(close) { Text(word(R.string.qq_report_close)) }
}

@Composable internal fun QqPhoneForm(vm: QqLibrary, status: SmsStatus, mint: Color, issue: SmsIssue?) {
    val focus = LocalFocusManager.current
    val number = vm.phoneNumber
    val code = vm.phoneCode
    var left by remember { mutableIntStateOf(vm.secondsLeft()) }
    val editable = !status.busy && !status.blocked
    val page = vm.verificationPage()
    val requested = vm.codeRequested()
    LaunchedEffect(status) {
        if (!editable) focus.clearFocus(force = true)
        left = vm.secondsLeft()
        while (left > 0) {
            delay(1000)
            left = vm.secondsLeft()
        }
    }
    var details by remember(issue, status) { mutableStateOf(false) }
    if (details && issue != null) {
        // Keep number and verification fields unmounted even while rewinding.
        val close = { details = false }
        Column(Modifier.fillMaxWidth().then(dismissBack(true, close)),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SmsDetails(issue, status, close)
        }
        return
    }
    Text(word(R.string.qq_phone), style = MaterialTheme.typography.titleMedium)
    if (issue != null) SmsFailureLabel(issue, status) else Text(word(when (status) {
        SmsStatus.SENT -> R.string.qq_sent
        SmsStatus.SEND_ERROR -> R.string.qq_send_failed
        SmsStatus.VERIFY_ERROR -> R.string.qq_verify_failed
        SmsStatus.CHALLENGE -> R.string.qq_challenge
        SmsStatus.NO_LINK -> R.string.qq_no_link
        SmsStatus.RETRY_SEND -> R.string.qq_retry_send
        SmsStatus.RETRY_SIGN_IN -> R.string.qq_retry_login
        else -> R.string.qq_number_hint
    }), textAlign = TextAlign.Center, fontSize = 14.sp, lineHeight = 20.sp)
    if (issue != null) {
        WaveTextButton({ details = true }) { Text(word(R.string.qq_report_open)) }
    }
    val retry = status == SmsStatus.RETRY_SEND || status == SmsStatus.RETRY_SIGN_IN
    if (status == SmsStatus.CHALLENGE && page != null) {
        key(page) {
            QqVerificationDialog(page, onDismiss = { vm.hideVerification(page) },
                onContinue = { vm.continueVerification(page) })
        }
    }
    if (retry) {
        NightButton(vm::reopenVerification, Modifier.fillMaxWidth().heightIn(min = 52.dp), accent = mint) {
            Text(word(R.string.qq_reopen_check), textAlign = TextAlign.Center)
        }
    }
    if (!status.blocked && !retry) {
        val button = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        val dismissKeyboard = KeyboardActions(onDone = { focus.clearFocus(force = true) })
        val sendLabel = when {
            status == SmsStatus.SENDING -> word(R.string.qq_sending)
            left > 0 -> language().res.getString(R.string.qq_sms_wait, left)
            status == SmsStatus.EDIT -> word(R.string.qq_send)
            else -> word(R.string.qq_resend)
        }
        val sendEnabled = editable && left == 0 && isMainlandMobile(number)
        val send: () -> Unit = {
            focus.clearFocus(force = true)
            vm.sendSms()
        }
        OutlinedTextField(number, vm::editPhone, Modifier.fillMaxWidth(), enabled = editable,
            singleLine = true, label = { Text(word(R.string.qq_number)) }, prefix = { Text("+86  ") },
            shape = RoundedCornerShape(18.dp), keyboardActions = dismissKeyboard,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone,
                imeAction = if (requested) ImeAction.Next else ImeAction.Done))
        // The text field and its action never compete for width on small displays.
        // Keep one primary action; a keyboard confirmation never sends an SMS.
        if (!requested) {
            NightButton(send, button, enabled = sendEnabled, accent = mint) {
                Text(sendLabel, textAlign = TextAlign.Center)
            }
        } else {
            OutlinedTextField(code, vm::editSms, Modifier.fillMaxWidth(), enabled = editable, singleLine = true,
                label = { Text(word(R.string.qq_sms_code)) }, shape = RoundedCornerShape(18.dp),
                visualTransformation = PasswordVisualTransformation(), keyboardActions = dismissKeyboard,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done))
            NightButton({
                focus.clearFocus(force = true)
                vm.signIn()
            }, button, enabled = editable && vm.canVerify(), accent = mint) {
                Text(word(if (status == SmsStatus.VERIFYING) R.string.qq_verifying else R.string.qq_verify))
            }
            WaveTextButton(send, enabled = sendEnabled) { Text(sendLabel, textAlign = TextAlign.Center) }
        }
    }
    WaveTextButton(vm::cancelCode) {
        Text(word(if (issue?.problem == SmsProblem.SERVICE || issue?.problem == SmsProblem.RECHECK) R.string.qq_scan_instead else R.string.qq_back))
    }
}

@Composable internal fun QqQrActions(image: Bitmap, weChat: Boolean, vm: QqLibrary) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember(image) { mutableStateOf(false) }
    var saving by remember(image) { mutableStateOf(false) }
    val res = language().res
    fun current() = vm.screen.value.let { it.step == QqStep.WAITING && it.code === image }
    fun save(uri: Uri?) {
        if (!current() || saving) return
        saving = true
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { saveQr(context.applicationContext, image, uri) }
                val text = res.getString(if (ok) R.string.qq_saved else R.string.qq_save_error)
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            } finally { saving = false }
        }
    }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) save(uri)
    }
    Row(Modifier.fillMaxWidth()) {
        WaveTextButton({ confirm = true }, Modifier.weight(1f), enabled = !saving) {
            Text(word(R.string.qq_save_qr), textAlign = TextAlign.Center)
        }
        WaveTextButton({
            val app = if (weChat) "com.tencent.mm" else "com.tencent.mobileqq"
            try {
                context.startActivity(checkNotNull(context.packageManager.getLaunchIntentForPackage(app)))
            } catch (_: Exception) {
                Toast.makeText(context, res.getString(R.string.qq_open_error), Toast.LENGTH_SHORT).show()
            }
        }, Modifier.weight(1f)) {
            Text(word(if (weChat) R.string.qq_open_wx else R.string.qq_open_qq), textAlign = TextAlign.Center)
        }
    }
    if (confirm) VoyageDialog(onDismissRequest = { confirm = false },
        title = { Text(word(R.string.qq_save_qr)) }, text = { Text(word(R.string.qq_save_hint)) },
        confirmButton = {
            WaveTextButton({
                confirm = false
                if (current()) {
                    if (Build.VERSION.SDK_INT >= 29) save(null) else document.launch("NightWave-QR.png")
                }
            }) { Text(word(R.string.qq_save_qr)) }
        }, dismissButton = { WaveTextButton({ confirm = false }) { Text(word(R.string.cancel)) } })
}

private fun saveQr(context: Context, image: Bitmap, output: Uri?): Boolean {
    val resolver = context.contentResolver
    fun write(uri: Uri) {
        check(resolver.openOutputStream(uri)?.use { image.compress(Bitmap.CompressFormat.PNG, 100, it) } == true)
    }
    return runCatching {
        if (output != null) write(output)
        else if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "NightWave-" + System.currentTimeMillis() + ".png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NightWave")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val pending = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            try {
                write(pending)
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                check(resolver.update(pending, values, null, null) == 1)
            } catch (e: Exception) {
                resolver.delete(pending, null, null)
                throw e
            }
        } else return false
    }.isSuccess
}
