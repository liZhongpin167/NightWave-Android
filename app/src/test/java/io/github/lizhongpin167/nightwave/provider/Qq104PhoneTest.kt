package io.github.lizhongpin167.nightwave.provider

import io.github.lizhongpin167.nightwave.provider.qq.*
import org.junit.Assert.*
import org.junit.Test

class Qq104PhoneTest {
    private val phone = "13000000000"

    @Test fun formattedPasteKeepsLeadingZerosAndNeverExtractsFromText() {
        val fields = SmsFields()
        fields.editNumber("＋８６ １３０-００００-００００")
        assertEquals(phone, fields.number)
        fields.editCode("００ １２-３４")
        assertEquals("001234", fields.code)
        fields.editNumber("mobile 13000000001")
        fields.editCode("Code: 455433")
        fields.editCode("000000000")
        assertEquals(phone, fields.number)
        assertEquals("001234", fields.code)
        assertFalse(fields.toString().contains(phone))
        assertFalse(fields.toString().contains("001234"))
    }

    @Test fun editingRecipientInvalidatesCodeAndClosingErasesBothFields() {
        val fields = SmsFields()
        fields.editNumber(phone)
        fields.editCode("012345")
        fields.editNumber("+86 130 0000 0000")
        assertEquals("012345", fields.code)
        fields.editNumber("8613000000001")
        assertEquals("13000000001", fields.number)
        assertEquals("", fields.code)
        fields.editCode("000007")
        fields.clear()
        assertEquals("", fields.number)
        assertEquals("", fields.code)
    }

    @Test fun onlyTheActivePageCanContinueAndOnlyWhileItIsOpen() {
        val first = requireNotNull(QqVerification.from("https://example.qq.com/check", true))
        val other = requireNotNull(QqVerification.from("https://example.qq.com/check", true))
        for (status in SmsStatus.entries) {
            assertEquals(status == SmsStatus.CHALLENGE, status.accepts(first, first))
            assertFalse(status.accepts(first, other))
            assertFalse(status.accepts(first, null))
            assertFalse(status.accepts(null, first))
            assertEquals(status in setOf(SmsStatus.EDIT, SmsStatus.SENT, SmsStatus.SEND_ERROR, SmsStatus.VERIFY_ERROR),
                status.accepts(null, null))
        }
    }

    @Test fun anUnconfirmedSendNeverEnablesTheOtpField() {
        val gate = SmsAttempt { 0L }
        assertTrue(gate.start(phone))
        gate.challenged()
        assertFalse(gate.sentTo(phone))
        assertTrue(gate.start(phone))
        gate.sent(phone)
        assertTrue(gate.sentTo(phone))
        assertFalse(gate.sentTo("13000000001"))
        gate.clear()
        assertFalse(gate.sentTo(phone))
        assertEquals(60, gate.secondsLeft())
    }

    @Test fun lateVisualCallbackCannotReactivateAFailedPage() {
        assertEquals(CheckView.SHOWN, CheckView.LOADING.committed())
        assertEquals(CheckView.BLOCKED, CheckView.LOADING.stopped())
        assertEquals(CheckView.REDIRECT_STOPPED, CheckView.SHOWN.stopped())
        for (stage in listOf(CheckView.TIMEOUT, CheckView.NETWORK, CheckView.HTTP, CheckView.BLOCKED, CheckView.ENGINE)) {
            assertTrue(stage.failed)
            assertFalse(stage.committed().shown)
        }
    }
}
