package cash.p.lightningkit

import cash.p.lightningkit.ports.LightningServices
import kotlinx.coroutines.flow.StateFlow

interface LightningKit {
    val nodeState: StateFlow<LightningNodeState>
    val channels: StateFlow<List<LightningChannel>>
    val payments: StateFlow<List<LightningPayment>>

    suspend fun start()
    suspend fun stop()
    suspend fun sync()
    suspend fun connectPeer(peer: LightningPeer)
    suspend fun openChannel(request: OpenChannelRequest): LightningChannelId
    suspend fun closeChannel(channelId: LightningChannelId, force: Boolean = false)
    suspend fun createInvoice(request: CreateInvoiceRequest): LightningInvoice
    suspend fun payInvoice(invoice: String): LightningPaymentId
}

interface LightningKitFactory {
    fun create(config: LightningConfig, services: LightningServices): LightningKit
}
