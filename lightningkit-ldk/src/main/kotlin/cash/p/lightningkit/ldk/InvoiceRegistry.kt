package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningStore
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal enum class InvoiceStatus {
    /** Issued, not yet paid. */
    CREATED,

    /** A matching payment is being claimed. */
    CLAIMING,

    /** A matching payment was claimed. */
    CLAIMED,

    /** Reserved for cleanup (not transitioned in Phase 1). */
    REJECTED,
    EXPIRED,
}

internal data class InvoiceRecord(
    val paymentHashHex: String,
    val encodedInvoice: String,
    val amountMsat: Long?,
    val expiresAtSeconds: Long,
    val paymentIdHex: String?,
    val status: InvoiceStatus,
)

/**
 * Durable, atomic registry of the invoices this node issued, used to decide whether to claim an
 * incoming payment and to keep that decision idempotent across replays and restarts.
 *
 * State is mirrored in memory and persisted to [store] under [NAMESPACE], keyed by payment-hash hex.
 * Every mutation writes to the store FIRST and only updates memory on success, so the two never
 * diverge; a store failure leaves the in-memory state untouched and is surfaced to the caller
 * (RETRY / false) so LDK replays the event.
 *
 * The implementation is synchronous (the LDK event handler is not a coroutine), so it guards its
 * critical sections with a [ReentrantLock] rather than a coroutine `Mutex`.
 */
internal class InvoiceRegistry(private val store: LightningStore) {

    private val lock = ReentrantLock()
    private val records = mutableMapOf<String, InvoiceRecord>()
    private var loaded = false

    /** Persists a freshly issued invoice BEFORE it is handed to the user. Throws if it can't be saved. */
    fun register(record: InvoiceRecord) = lock.withLock {
        ensureLoaded()
        write(record)
        records[record.paymentHashHex] = record
    }

    /** See [LdkEventSink.decideClaim]. Atomic and durable. */
    fun decide(paymentHash: ByteArray, paymentId: ByteArray?, amountMsat: Long): ClaimDecision = lock.withLock {
        ensureLoaded()
        val key = paymentHash.toHexString()
        val record = records[key] ?: return ClaimDecision.REJECT
        if (record.amountMsat != null && amountMsat < record.amountMsat) return ClaimDecision.REJECT

        val incomingId = paymentId?.toHexString()
        return when (record.status) {
            InvoiceStatus.CLAIMING, InvoiceStatus.CLAIMED ->
                // Same payment (or no id to tell apart) → replay; claim_funds is idempotent.
                // A different id on an already-claimed invoice is a second payment → reject.
                if (incomingId == null || incomingId == record.paymentIdHex) ClaimDecision.CLAIM
                else ClaimDecision.REJECT

            InvoiceStatus.CREATED -> {
                val updated = record.copy(status = InvoiceStatus.CLAIMING, paymentIdHex = incomingId)
                if (!persistAndCache(updated)) ClaimDecision.RETRY else ClaimDecision.CLAIM
            }

            InvoiceStatus.REJECTED, InvoiceStatus.EXPIRED -> ClaimDecision.REJECT
        }
    }

    /**
     * Best-effort transition of an issued invoice to CLAIMED. This is NOT the durable record of the
     * received funds — that is the caller's [ReceivedPaymentLog]; this only keeps the invoice's own
     * lifecycle/idempotency state. Returns false if the status update could not be persisted.
     */
    fun markClaimed(paymentHash: ByteArray, paymentId: ByteArray?): Boolean = lock.withLock {
        ensureLoaded()
        val key = paymentHash.toHexString()
        val record = records[key] ?: return true
        if (record.status == InvoiceStatus.CLAIMED) return true
        val updated = record.copy(
            status = InvoiceStatus.CLAIMED,
            paymentIdHex = paymentId?.toHexString() ?: record.paymentIdHex,
        )
        return persistAndCache(updated)
    }

    private fun persistAndCache(record: InvoiceRecord): Boolean {
        val saved = try {
            write(record)
            true
        } catch (error: Throwable) {
            false
        }
        if (saved) records[record.paymentHashHex] = record
        return saved
    }

    private fun write(record: InvoiceRecord) =
        store.write(NAMESPACE, SECONDARY, record.paymentHashHex, encode(record).toByteArray(Charsets.UTF_8))

    private fun ensureLoaded() {
        if (loaded) return
        store.list(NAMESPACE, SECONDARY).forEach { key ->
            store.read(NAMESPACE, SECONDARY, key)?.let { bytes ->
                // The store key is the payment-hash hex and the source of truth for it.
                records[key] = decode(String(bytes, Charsets.UTF_8)).copy(paymentHashHex = key)
            }
        }
        loaded = true
    }

    private fun encode(record: InvoiceRecord): String = listOf(
        record.status.name,
        record.amountMsat?.toString().orEmpty(),
        record.expiresAtSeconds.toString(),
        record.paymentIdHex.orEmpty(),
        record.encodedInvoice, // last: a bech32 invoice contains no newline
    ).joinToString("\n")

    private fun decode(serialized: String): InvoiceRecord {
        val parts = serialized.split("\n", limit = FIELD_COUNT)
        return InvoiceRecord(
            paymentHashHex = "", // overwritten with the store key by ensureLoaded
            status = InvoiceStatus.valueOf(parts[0]),
            amountMsat = parts[1].ifEmpty { null }?.toLong(),
            expiresAtSeconds = parts[2].toLong(),
            paymentIdHex = parts[3].ifEmpty { null },
            encodedInvoice = parts[4],
        )
    }

    private companion object {
        const val NAMESPACE = "invoices"
        const val SECONDARY = ""
        const val FIELD_COUNT = 5
    }
}
