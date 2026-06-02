package cash.p.lightningkit.ldk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedPaymentLogTest {

    private val hash = ByteArray(32) { 1 }
    private val paymentId = ByteArray(32) { 2 }

    @Test
    fun record_persistsBeforeReturn_visibleToNewLogOnSameStore() {
        val store = FakeLightningStore()
        assertTrue(ReceivedPaymentLog(store).record(hash, paymentId, 1000L, 100L))

        assertEquals(1, ReceivedPaymentLog(store).all().size)
    }

    @Test
    fun record_isIdempotentByPaymentId() {
        val log = ReceivedPaymentLog(FakeLightningStore())
        log.record(hash, paymentId, 1000L, 100L)
        log.record(hash, paymentId, 1000L, 100L)

        assertEquals(1, log.all().size)
    }

    @Test
    fun record_noMatchingInvoice_stillRecordsTheFundFact() {
        // No InvoiceRegistry is involved: a received payment is durable regardless of invoice state.
        assertTrue(ReceivedPaymentLog(FakeLightningStore()).record(hash, paymentId, 1000L, 100L))
    }

    @Test
    fun record_storeWriteFails_returnsFalse() {
        val store = FakeLightningStore().apply { failWrites = true }
        assertFalse(ReceivedPaymentLog(store).record(hash, paymentId, 1000L, 100L))
    }
}
