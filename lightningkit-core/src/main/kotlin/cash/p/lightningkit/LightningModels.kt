package cash.p.lightningkit

enum class LightningNetwork {
    MAINNET,
    TESTNET,
    SIGNET,
    REGTEST
}

data class LightningConfig(
    val network: LightningNetwork,
    val nodeEntropy: ByteArray,
    val storageNamespace: String,
    val currentBlock: LightningBlock,
)

sealed class LightningNodeState {
    data object Stopped : LightningNodeState()
    data object Starting : LightningNodeState()
    data class Running(val nodeId: String) : LightningNodeState()
    data class Failed(val message: String, val cause: Throwable? = null) : LightningNodeState()
}

@JvmInline
value class LightningChannelId(val value: String)

@JvmInline
value class LightningPaymentId(val value: String)

data class LightningPeer(
    val nodeId: String,
    val host: String,
    val port: Int,
)

enum class LightningChannelState {
    PENDING,
    READY,
    CLOSING,
    CLOSED
}

data class LightningChannel(
    val id: LightningChannelId,
    val state: LightningChannelState,
    val capacitySat: Long,
    val localBalanceMsat: Long,
    val remoteBalanceMsat: Long,
    val counterpartyNodeId: String,
    val fundingOutPoint: LightningOutPoint? = null,
)

data class OpenChannelRequest(
    val peer: LightningPeer,
    val localFundingSat: Long,
    val pushMsat: Long = 0,
    val announceChannel: Boolean = false,
)

data class CreateInvoiceRequest(
    val amountMsat: Long?,
    val description: String,
    val expirySeconds: Long = DEFAULT_INVOICE_EXPIRY_SECONDS,
)

data class LightningInvoice(
    val encoded: String,
    val paymentHash: ByteArray,
    val amountMsat: Long?,
    val expiresAtSeconds: Long,
)

enum class LightningPaymentStatus {
    PENDING,
    SUCCEEDED,
    FAILED
}

data class LightningPayment(
    val id: LightningPaymentId,
    val paymentHash: ByteArray,
    val status: LightningPaymentStatus,
    val amountMsat: Long?,
    val createdAtSeconds: Long,
    val completedAtSeconds: Long? = null,
)

data class LightningBlock(
    val hash: ByteArray,
    val header: ByteArray,
    val height: Int,
)

data class LightningBlockTransaction(
    val index: Long,
    val rawTransaction: ByteArray,
)

data class LightningOutPoint(
    val txId: ByteArray,
    val outputIndex: Long,
)

private const val DEFAULT_INVOICE_EXPIRY_SECONDS = 3600L
