package cash.p.lightningkit.ldk

import cash.p.lightningkit.LightningBlock
import cash.p.lightningkit.LightningBlockTransaction
import cash.p.lightningkit.ports.LightningChainListener
import org.ldk.structs.ChainMonitor
import org.ldk.structs.ChannelManager
import org.ldk.structs.Confirm
import org.ldk.structs.TwoTuple_usizeTransactionZ

/**
 * Drives LDK chain sync from our bitcoin-kit [LightningChainListener] events.
 *
 * Every chain event is forwarded to BOTH `Confirm` consumers — the [ChannelManager] and the
 * [ChainMonitor] — because LDK requires both to be kept in sync with the chain.
 *
 * ## Ordering
 * LDK's `Confirm` requires that, for a block, `transactions_confirmed` (with each transaction's EXACT
 * in-block index) is delivered before `best_block_updated` for that height, and that a block's
 * transactions are provided in ascending in-block order. The first is guaranteed by the upstream
 * bitcoin-kit chain source (it emits onTransactionsConfirmed before onBestBlockChanged, in block
 * order); the second is enforced here by sorting the txdata by index.
 *
 * [onBlocksDisconnected] is never invoked: the chain source surfaces reorgs as
 * onTransactionsUnconfirmed + onBestBlockChanged, which the `Confirm` model consumes directly.
 */
internal class LdkChainSyncAdapter(
    channelManager: ChannelManager,
    chainMonitor: ChainMonitor,
) : LightningChainListener {

    private val confirms: List<Confirm> = listOf(channelManager.as_Confirm(), chainMonitor.as_Confirm())

    override fun onTransactionsConfirmed(block: LightningBlock, transactions: List<LightningBlockTransaction>) {
        val txdata = transactions
            .sortedBy { it.index }
            .map { TwoTuple_usizeTransactionZ.of(it.index, it.rawTransaction) }
            .toTypedArray()
        confirms.forEach { it.transactions_confirmed(block.header, txdata, block.height) }
    }

    override fun onTransactionsUnconfirmed(txIds: List<ByteArray>) {
        txIds.forEach { txId -> confirms.forEach { it.transaction_unconfirmed(txId) } }
    }

    override fun onBestBlockChanged(block: LightningBlock) {
        confirms.forEach { it.best_block_updated(block.header, block.height) }
    }

    override fun onBlocksDisconnected(blocks: List<LightningBlock>) {
        // Fail-fast rather than silently no-op: the chain source expresses reorgs via
        // onTransactionsUnconfirmed + onBestBlockChanged and is expected never to emit a block
        // disconnect. If that contract ever changes, a silent no-op would hide the reorg.
        check(blocks.isEmpty()) {
            "onBlocksDisconnected received ${blocks.size} block(s); reorgs are expected via " +
                "onTransactionsUnconfirmed + onBestBlockChanged. Confirm-side reorg handling needs revisiting."
        }
    }
}
