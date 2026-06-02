package cash.p.lightningkit.ldk

/**
 * The node-side collaborator the [LdkEventHandler] reports to. Implemented by the node (which owns
 * the invoice registry, the payments/channels state, and persistence).
 *
 * Methods that persist return `true` on success; `false` makes the handler reply to LDK with a
 * replay so the event is re-delivered rather than lost (fund-/state-critical paths).
 */
internal interface LdkEventSink {

    /**
     * Atomically decides whether to claim an incoming payment, given that the caller already holds a
     * preimage. The implementation must, in one atomic step, verify the payment matches an invoice we
     * issued, that the amount is sufficient, and handle the claim-idempotency by [paymentId]:
     *
     * - Unknown invoice or insufficient amount → [ClaimDecision.REJECT].
     * - First claim for this invoice → mark it claiming with [paymentId] and return [ClaimDecision.CLAIM].
     * - Same [paymentId] already claiming/claimed → return [ClaimDecision.CLAIM]. This is a REPLAY of the
     *   SAME payment (e.g. a crash between deciding and claiming). `claim_funds` is idempotent, so the
     *   replay must be re-claimed, NEVER failed back — failing here would reject our own valid payment.
     * - DIFFERENT [paymentId] for an invoice already claimed → [ClaimDecision.REJECT] (a one-shot
     *   invoice paid a second time).
     * - [paymentId] is null → treat as CLAIM (do not risk failing a valid replay); de-duplication then
     *   falls back to [onPaymentClaimed] keyed by payment hash.
     * - Transient registry/storage failure → [ClaimDecision.RETRY] (the handler replays the event).
     */
    fun decideClaim(paymentHash: ByteArray, paymentId: ByteArray?, amountMsat: Long): ClaimDecision

    /**
     * Records a claimed (received) payment. Must be IDEMPOTENT: LDK may deliver multiple
     * PaymentClaimed events for the same payment, so de-duplicate by [paymentId] (or by payment hash
     * when [paymentId] is null). Returns false if it could not be durably recorded.
     */
    fun onPaymentClaimed(paymentHash: ByteArray, paymentId: ByteArray?, amountMsat: Long): Boolean

    /** Signals that channel state changed; the node re-derives it from channelManager.list_channels(). */
    fun onChannelsChanged()

    /** Persists spendable-output descriptors (closed-channel funds) for later sweep. */
    fun persistSpendableOutputs(serializedDescriptors: List<ByteArray>): Boolean
}

internal enum class ClaimDecision {
    /** First claim, or a replay of the same payment — claim (claim_funds is idempotent). */
    CLAIM,

    /** Unknown invoice, amount mismatch, or a different payment for an already-claimed invoice. */
    REJECT,

    /** Transient failure while deciding (registry/storage unavailable) — replay the event. */
    RETRY,
}
