package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningLogSink
import org.ldk.structs.ChannelManager
import org.ldk.structs.Event
import org.ldk.structs.EventHandler
import org.ldk.structs.ReplayEvent
import org.ldk.structs.Result_NoneReplayEventZ

/**
 * Translates LDK [Event]s into node actions for a Phase 1 receive-only node.
 *
 * Returning [Result_NoneReplayEventZ.err] (a replay) tells LDK to re-deliver the event later. This is
 * used for fund-/state-critical persistence failures (claimed payments, spendable outputs) so a
 * crash can never silently drop them.
 *
 * [handle_event] must NEVER throw: LDK calls it across the FFI boundary, and an exception would skip
 * the replay contract entirely. Every dispatch is wrapped in an exception barrier that replays on any
 * uncaught error, and logging is best-effort so a failing log sink cannot break the event loop.
 */
internal class LdkEventHandler(
    private val channelManager: ChannelManager,
    private val sink: LdkEventSink,
    private val logSink: LightningLogSink,
) : EventHandler.EventHandlerInterface {

    override fun handle_event(event: Event): Result_NoneReplayEventZ =
        try {
            dispatch(event)
        } catch (error: Throwable) {
            logSink.logSafely("Event handling threw for ${event.javaClass.simpleName}; replaying. ${error.message}")
            replay()
        }

    private fun dispatch(event: Event): Result_NoneReplayEventZ = when (event) {
        is Event.PaymentClaimable -> handlePaymentClaimable(event)
        is Event.PaymentClaimed -> handlePaymentClaimed(event)
        is Event.SpendableOutputs -> handleSpendableOutputs(event)

        is Event.ChannelPending, is Event.ChannelReady, is Event.ChannelClosed -> {
            sink.onChannelsChanged()
            ok()
        }

        is Event.OpenChannelRequest -> {
            // With auto-accept (manually_accept_inbound = false) LDK should never deliver this.
            logSink.logSafely("Unexpected OpenChannelRequest with auto-accept enabled — config mismatch.")
            ok()
        }

        else -> {
            // Funding/sending/onion events are not used in Phase 1; record and consume them.
            logSink.logSafely("Unhandled LDK event: ${event.javaClass.simpleName}")
            ok()
        }
    }

    private fun handlePaymentClaimable(event: Event.PaymentClaimable): Result_NoneReplayEventZ {
        val preimage = event.purpose.preimage().bytesOrNull()
        if (preimage == null) {
            // Without a preimage we can never claim; fail it back immediately rather than let it hang.
            channelManager.fail_htlc_backwards(event.payment_hash)
            logSink.logSafely("Failed incoming HTLC back: no preimage in payment purpose.")
            return ok()
        }
        return when (sink.decideClaim(event.payment_hash, event.payment_id.bytesOrNull(), event.amount_msat)) {
            ClaimDecision.CLAIM -> {
                channelManager.claim_funds(preimage)
                ok()
            }

            ClaimDecision.REJECT -> {
                channelManager.fail_htlc_backwards(event.payment_hash)
                logSink.logSafely("Failed incoming HTLC back: unknown invoice, amount mismatch, or repeat of an already-claimed invoice.")
                ok()
            }

            // Transient: couldn't decide. Replay rather than wrongly failing a possibly-valid payment.
            ClaimDecision.RETRY -> replay()
        }
    }

    // Success is recorded only here (on PaymentClaimed), never on PaymentClaimable. Replay until the
    // payment is durably recorded so a crash right after claiming cannot lose the success.
    private fun handlePaymentClaimed(event: Event.PaymentClaimed): Result_NoneReplayEventZ {
        val recorded = sink.onPaymentClaimed(event.payment_hash, event.payment_id.bytesOrNull(), event.amount_msat)
        return if (recorded) ok() else replay()
    }

    // Spendable outputs are our funds from a closed channel. Persist the descriptors for a later sweep;
    // if persistence fails, REPLAY so LDK re-delivers them instead of dropping the funds.
    private fun handleSpendableOutputs(event: Event.SpendableOutputs): Result_NoneReplayEventZ {
        val serialized = event.outputs.map { it.write() }
        return if (sink.persistSpendableOutputs(serialized)) ok() else replay()
    }

    private companion object {
        fun ok(): Result_NoneReplayEventZ = Result_NoneReplayEventZ.ok()
        fun replay(): Result_NoneReplayEventZ = Result_NoneReplayEventZ.err(ReplayEvent.of())
    }
}
