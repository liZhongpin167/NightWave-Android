package io.github.lizhongpin167.nightwave.provider.qq

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class SmsStatus {
    EDIT, SENDING, SENT, VERIFYING, SEND_ERROR, VERIFY_ERROR, CHALLENGE, NO_LINK, RETRY_SEND, RETRY_SIGN_IN;
    val blocked get() = this == CHALLENGE || this == NO_LINK
    val busy get() = this == SENDING || this == VERIFYING

    // Late taps and IME callbacks from the old form cannot resume a paused check.
    fun accepts(current: QqVerification?, action: QqVerification?): Boolean =
        if (action != null) this == CHALLENGE && current === action
        else current == null && !blocked && !busy && this != RETRY_SEND && this != RETRY_SIGN_IN
}

internal fun isMainlandMobile(value: String) = value.matches(Regex("1[3-9][0-9]{9}"))
internal fun isSmsCode(value: String) = value.length in 4..8 && value.all { it in '0'..'9' }

// Keep the cooldown if the user closes the form. No saved state or persistent number.
internal class SmsAttempt(private val now: () -> Long) {
    private var pending = false
    private var nextRequest = 0L
    private var recipient: String? = null
    fun secondsLeft() = ((nextRequest - now()).coerceAtLeast(0L) + 999L).div(1000L).toInt()
    fun start(number: String): Boolean {
        if (pending || !isMainlandMobile(number) || secondsLeft() > 0) return false
        pending = true
        recipient = null
        return true
    }
    fun sent(number: String) {
        check(pending)
        pending = false
        recipient = number
        nextRequest = now() + 60_000L
    }
    // A challenge is not confirmation of an SMS. Never retry a request in the background.
    fun challenged() { pending = false }
    fun unresolved() {
        if (pending) nextRequest = now() + 60_000L
        pending = false
    }
    fun sentTo(number: String) = recipient == number
    fun canVerify(number: String, code: String) = sentTo(number) && isSmsCode(code)
    fun clear() { unresolved(); recipient = null }
}

// Owned by the current phone flow, never SavedStateHandle, screen state or a data class.
// A width change can replace the entire form while the provider's check is still open.
internal class SmsFields {
    override fun toString() = "SMS form"

    var number by mutableStateOf("")
        private set
    var code by mutableStateOf("")
        private set

    fun editNumber(raw: String) {
        val input = cleaned(raw) ?: return
        val digits = when {
            input.startsWith("+86") -> input.drop(3)
            input.length == 13 && input.startsWith("86") -> input.drop(2)
            else -> input
        }
        if (digits.length <= 11 && digits.all { it in '0'..'9' } && digits != number) {
            number = digits
            code = ""
        }
    }

    fun editCode(raw: String) {
        val digits = cleaned(raw) ?: return
        if (digits.length <= 8 && digits.all { it in '0'..'9' }) code = digits
    }

    // Accept grouped digits pasted from a phone keyboard, but never extract numbers
    // from messages, URLs or arbitrary clipboard text. Keep zero-padded codes intact.
    private fun cleaned(raw: String): String? {
        if (raw.length > 40) return null
        return buildString {
            for (c in raw) when {
                c in '0'..'9' || c == '+' -> append(c)
                c in '０'..'９' -> append('0' + (c - '０'))
                c == '＋' -> append('+')
                c == '-' || c.isWhitespace() -> Unit
                else -> return null
            }
        }
    }

    fun clear() {
        number = ""
        code = ""
    }
}
