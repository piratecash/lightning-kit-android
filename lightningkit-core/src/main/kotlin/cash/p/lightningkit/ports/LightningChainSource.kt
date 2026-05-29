package cash.p.lightningkit.ports

import cash.p.lightningkit.LightningBlock
import cash.p.lightningkit.LightningBlockTransaction
import cash.p.lightningkit.LightningOutPoint

interface LightningChainSource {
    val bestBlock: LightningBlock?

    fun registerTx(txId: ByteArray, scriptPubKey: ByteArray)
    fun registerOutput(outPoint: LightningOutPoint, scriptPubKey: ByteArray, blockHash: ByteArray?)
    fun rawTransaction(txId: ByteArray): ByteArray?
    fun addListener(listener: LightningChainListener)
    fun removeListener(listener: LightningChainListener)
}

interface LightningChainListener {
    fun onTransactionsConfirmed(block: LightningBlock, transactions: List<LightningBlockTransaction>)
    fun onTransactionsUnconfirmed(txIds: List<ByteArray>)
    fun onBestBlockChanged(block: LightningBlock)
    fun onBlocksDisconnected(blocks: List<LightningBlock>)
}
