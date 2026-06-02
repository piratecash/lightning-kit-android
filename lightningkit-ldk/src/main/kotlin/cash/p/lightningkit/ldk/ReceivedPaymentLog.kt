package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningStore
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal data class ReceivedPayment(
    val paymentHashHex: String,
    val paymentIdHex: String?,
    val amountMsat: Long,
    val claimedAtSeconds: Long,
)

/**
 * The durable record of payments this node has received (claimed). This — not [InvoiceRegistry] — is
 * the authoritative fund-fact: a claimed payment is recorded here regardless of whether a matching
 * invoice still exists, so a lost/corrupt invoice registry can never make us forget that we were paid.
 *
 * [record] is the durability gate for `onPaymentClaimed`: it persists FIRST and only updates memory
 * on success, returning false (→ the event handler replays) if it could not be saved. It is
 * idempotent by payment id (falling back to payment hash), since LDK may deliver PaymentClaimed more
 * than once for the same payment.
 *
 * Synchronous like [InvoiceRegistry], so it uses a [ReentrantLock], not a coroutine `Mutex`.
 */
internal class ReceivedPaymentLog(private val store: LightningStore) {

    private val lock = ReentrantLock()
    private val payments = mutableMapOf<String, ReceivedPayment>()
    private var loaded = false

    /** Durably records a claimed payment. Idempotent. Returns false if it could not be persisted. */
    fun record(paymentHash: ByteArray, paymentId: ByteArray?, amountMsat: Long, claimedAtSeconds: Long): Boolean =
        lock.withLock {
            ensureLoaded()
            val key = (paymentId ?: paymentHash).toHexString()
            if (payments.containsKey(key)) return true
            val payment = ReceivedPayment(paymentHash.toHexString(), paymentId?.toHexString(), amountMsat, claimedAtSeconds)
            val saved = try {
                store.write(NAMESPACE, SECONDARY, key, encode(payment).toByteArray(Charsets.UTF_8))
                true
            } catch (error: Throwable) {
                false
            }
            if (saved) payments[key] = payment
            return saved
        }

    fun all(): List<ReceivedPayment> = lock.withLock {
        ensureLoaded()
        payments.values.toList()
    }

    private fun ensureLoaded() {
        if (loaded) return
        store.list(NAMESPACE, SECONDARY).forEach { key ->
            store.read(NAMESPACE, SECONDARY, key)?.let { bytes ->
                payments[key] = decode(String(bytes, Charsets.UTF_8))
            }
        }
        loaded = true
    }

    private fun encode(payment: ReceivedPayment): String = listOf(
        payment.paymentHashHex,
        payment.paymentIdHex.orEmpty(),
        payment.amountMsat.toString(),
        payment.claimedAtSeconds.toString(),
    ).joinToString("\n")

    private fun decode(serialized: String): ReceivedPayment {
        val parts = serialized.split("\n", limit = FIELD_COUNT)
        return ReceivedPayment(
            paymentHashHex = parts[0],
            paymentIdHex = parts[1].ifEmpty { null },
            amountMsat = parts[2].toLong(),
            claimedAtSeconds = parts[3].toLong(),
        )
    }

    private companion object {
        const val NAMESPACE = "received_payments"
        const val SECONDARY = ""
        const val FIELD_COUNT = 4
    }
}
