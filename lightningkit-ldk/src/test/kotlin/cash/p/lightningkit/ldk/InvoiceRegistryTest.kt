package cash.p.lightningkit.ldk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceRegistryTest {

    private val hash = byteArrayOf(0xa9.toByte()) + ByteArray(31) { 1 }
    private val paymentId = ByteArray(32) { 2 }
    private val otherPaymentId = ByteArray(32) { 3 }

    private fun createdRecord(amountMsat: Long? = 1000L) = InvoiceRecord(
        paymentHashHex = hash.toHexString(),
        encodedInvoice = "lnbc1examplebech32invoice",
        amountMsat = amountMsat,
        expiresAtSeconds = 9_999L,
        paymentIdHex = null,
        status = InvoiceStatus.CREATED,
    )

    @Test
    fun register_persistsBeforeReturn_visibleToNewRegistryOnSameStore() {
        val store = FakeLightningStore()
        InvoiceRegistry(store).register(createdRecord())

        // A fresh registry must reload the persisted invoice from the store.
        val reloaded = InvoiceRegistry(store)
        assertEquals(ClaimDecision.CLAIM, reloaded.decide(hash, paymentId, 1000L))
    }

    @Test
    fun decide_created_marksClaimingDurably() {
        val store = FakeLightningStore()
        val registry = InvoiceRegistry(store)
        registry.register(createdRecord())

        assertEquals(ClaimDecision.CLAIM, registry.decide(hash, paymentId, 1000L))

        // The CLAIMING state with this paymentId is persisted: a reloaded registry replays it as CLAIM.
        assertEquals(ClaimDecision.CLAIM, InvoiceRegistry(store).decide(hash, paymentId, 1000L))
    }

    @Test
    fun decide_samePaymentIdReplay_returnsClaim() {
        val registry = claimingRegistry()
        assertEquals(ClaimDecision.CLAIM, registry.decide(hash, paymentId, 1000L))
    }

    @Test
    fun decide_differentPaymentId_returnsReject() {
        val registry = claimingRegistry()
        assertEquals(ClaimDecision.REJECT, registry.decide(hash, otherPaymentId, 1000L))
    }

    @Test
    fun decide_nullPaymentId_returnsClaim() {
        val registry = InvoiceRegistry(FakeLightningStore()).apply { register(createdRecord()) }
        assertEquals(ClaimDecision.CLAIM, registry.decide(hash, null, 1000L))
    }

    @Test
    fun decide_underpayment_returnsReject() {
        val registry = InvoiceRegistry(FakeLightningStore()).apply { register(createdRecord(amountMsat = 1000L)) }
        assertEquals(ClaimDecision.REJECT, registry.decide(hash, paymentId, 500L))
    }

    @Test
    fun decide_unknownInvoice_returnsReject() {
        assertEquals(ClaimDecision.REJECT, InvoiceRegistry(FakeLightningStore()).decide(hash, paymentId, 1000L))
    }

    @Test
    fun decide_storeWriteFails_returnsRetryWithoutMutatingMemory() {
        val store = FakeLightningStore()
        val registry = InvoiceRegistry(store).apply { register(createdRecord()) }

        store.failWrites = true
        assertEquals(ClaimDecision.RETRY, registry.decide(hash, paymentId, 1000L))

        // Memory was not mutated to CLAIMING(paymentId): otherwise a different id would now be REJECTed.
        // Still CREATED, so any id is accepted as a first claim.
        store.failWrites = false
        assertEquals(ClaimDecision.CLAIM, registry.decide(hash, otherPaymentId, 1000L))
    }

    @Test
    fun markClaimed_isIdempotent() {
        val registry = claimingRegistry()
        assertTrue(registry.markClaimed(hash, paymentId))
        assertTrue(registry.markClaimed(hash, paymentId))
    }

    @Test
    fun markClaimed_unknownInvoice_returnsTrue() {
        assertTrue(InvoiceRegistry(FakeLightningStore()).markClaimed(hash, paymentId))
    }

    @Test
    fun toHexString_signedByte_isExactlyTwoChars() {
        assertEquals("a9", byteArrayOf(0xa9.toByte()).toHexString())
    }

    private fun claimingRegistry(): InvoiceRegistry =
        InvoiceRegistry(FakeLightningStore()).apply {
            register(createdRecord())
            decide(hash, paymentId, 1000L) // CREATED -> CLAIMING(paymentId)
        }
}
