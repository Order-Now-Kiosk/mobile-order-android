package app.ordernow.mobile.ui

import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.PaymentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentWordsTest {
    private fun words(handoff: HandoffStatus, payment: PaymentStatus? = null) =
        sentWords(handoff, payment, paying = false, takingBack = false, late = false, long = false).first

    @Test
    fun `AC-08b 키오스크가 받기 전에는 카드를 꽂으라고 하지 않는다`() {
        assertFalse("카드" in words(HandoffStatus.PENDING))
        assertTrue("카드를 꽂아 주세요" in words(HandoffStatus.CLAIMED))
        assertEquals("결제가\n안 됐어요", words(HandoffStatus.CLAIMED, PaymentStatus.FAILED))
    }
}
