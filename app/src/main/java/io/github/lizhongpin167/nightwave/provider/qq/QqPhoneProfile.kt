package io.github.lizhongpin167.nightwave.provider.qq

import android.content.Context
import android.os.Build
import com.lladlam.melox.core.provider.qqmusic.PhoneProfile
import java.util.UUID

// Called lazily on the first explicit SMS request, on the IO dispatcher.
// Private to this QQ Music integration (app backup disabled). Never read the
// Android ID, IMEI, phone number, account, or another application's identifier.
@Synchronized
internal fun qqPhoneProfile(context: Context): PhoneProfile {
    val store = context.getSharedPreferences("qq-phone-installation", Context.MODE_PRIVATE)
    val id = store.getString("id", null) ?: UUID.randomUUID().toString().replace("-", "").also {
        check(store.edit().putString("id", it).commit())
    }
    val version = Regex("^[0-9]{1,3}(?:\\.[0-9]{1,3}){0,2}").find(Build.VERSION.RELEASE)?.value
        ?: error("Android release unavailable")
    return PhoneProfile(id, version)
}
