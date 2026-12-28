package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.PhoneCodeField
import com.lladlam.melox.core.provider.qqmusic.PhoneTipSource
import com.lladlam.melox.core.provider.qqmusic.PhoneFailure
import com.lladlam.melox.core.provider.qqmusic.PhoneFault
import java.io.IOException
import java.io.InterruptedIOException

// UI state must never contain the response, exception, SMS, number or verification URL.
internal enum class SmsProblem { SERVICE, HTTP, TIMEOUT, NETWORK, FORMAT, ACCOUNT, SESSION, RECHECK, LOCAL, OTHER }
internal enum class SmsHint { INVALID, EXPIRED, FREQUENT, AUTH, OFFICIAL, BIND, CHOOSE, DEVICE, UPGRADE, VERIFY, QR }
internal data class SmsIssue(
    val problem: SmsProblem,
    val status: Int? = null,
    val field: PhoneCodeField? = null,
    val hint: SmsHint? = null,
    val tipSource: PhoneTipSource? = null,
    val afterCheck: Boolean = false,
)

// Never display arbitrary provider messages or extract digits from them.
private fun serviceHint(message: String?): SmsHint? =
    when (message?.trim()?.trimEnd('。', '！', '!', '.')) {
        "请在QQ音乐客户端登录", "请使用QQ音乐客户端登录", "请在QQ音乐客户端完成验证",
        "请在QQ音乐App内完成验证", "请前往QQ音乐客户端验证" -> SmsHint.OFFICIAL
        "手机号未绑定", "该手机号未绑定账号", "请先绑定手机号", "手机号未绑定QQ音乐账号" -> SmsHint.BIND
        "请选择登录账号", "请选择要登录的账号", "该手机号绑定了多个账号" -> SmsHint.CHOOSE
        "登录设备数已达上限", "登录设备数量已达上限", "登录设备已达上限" -> SmsHint.DEVICE
        "客户端版本过低", "当前版本过低，请升级到最新版本", "请升级到最新版本" -> SmsHint.UPGRADE
        "需要安全验证", "请完成安全验证", "请先完成安全验证" -> SmsHint.VERIFY
        "请使用QQ或微信登录", "请使用扫码登录", "请使用扫码方式登录" -> SmsHint.QR
        "验证码错误", "短信验证码错误", "验证码不正确", "短信验证码不正确" -> SmsHint.INVALID
        "验证码已过期", "短信验证码已过期", "验证码已失效", "验证码过期" -> SmsHint.EXPIRED
        "请求过于频繁", "操作过于频繁", "操作频繁，请稍后再试", "请求频繁，请稍后再试" -> SmsHint.FREQUENT
        else -> null
    }

internal fun smsIssue(error: Exception, submittedCode: String? = null): SmsIssue = when (error) {
    is PhoneFailure -> when (error.kind) {
        PhoneFault.SERVICE -> {
            // Only a known JSON status field can supply a number. Do not echo an
            // entered OTP, including a zero-padded one, even in a malformed reply.
            val submitted = submittedCode?.toIntOrNull()
            val status = error.status?.takeIf {
                error.field != null && it != 0 && it != submitted && -it != submitted
            }
            // Do not let a generic top-level error hide an actionable nested tip.
            // No meaning is assigned to 20351 without an explicit, recognized hint.
            val matched = error.tips.firstNotNullOfOrNull { tip ->
                serviceHint(tip.text)?.let { it to tip.source }
            }
            val hint = matched?.first ?: serviceHint(error.message) ?:
                if (error.field == PhoneCodeField.LOGIN_SERVER) when (status) {
                    20271 -> SmsHint.INVALID
                    20274 -> SmsHint.BIND
                    20279 -> SmsHint.DEVICE
                    100001, 104604 -> SmsHint.FREQUENT
                    104400 -> if (submittedCode != null) SmsHint.AUTH else null
                    else -> null
                } else null
            SmsIssue(SmsProblem.SERVICE, status, error.field, hint,
                matched?.second ?: error.tips.firstOrNull()?.source)
        }
        PhoneFault.RECHECK -> SmsIssue(SmsProblem.RECHECK)
        PhoneFault.HTTP -> SmsIssue(SmsProblem.HTTP, error.status?.takeIf { it in 100..599 })
        PhoneFault.FORMAT -> SmsIssue(SmsProblem.FORMAT)
        PhoneFault.ACCOUNT -> SmsIssue(SmsProblem.ACCOUNT)
        PhoneFault.SESSION -> SmsIssue(SmsProblem.SESSION)
    }
    is InterruptedIOException -> SmsIssue(SmsProblem.TIMEOUT)
    is IOException -> SmsIssue(SmsProblem.NETWORK)
    else -> SmsIssue(SmsProblem.OTHER)
}
