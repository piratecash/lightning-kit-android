package cash.p.lightningkit.ldk

import cash.p.lightningkit.CreateInvoiceRequest
import cash.p.lightningkit.LightningChannel
import cash.p.lightningkit.LightningChannelId
import cash.p.lightningkit.LightningChannelState
import cash.p.lightningkit.LightningConfig
import cash.p.lightningkit.LightningInvoice
import cash.p.lightningkit.LightningKit
import cash.p.lightningkit.LightningNodeState
import cash.p.lightningkit.LightningOutPoint
import cash.p.lightningkit.LightningPayment
import cash.p.lightningkit.LightningPaymentId
import cash.p.lightningkit.LightningPaymentStatus
import cash.p.lightningkit.LightningPeer
import cash.p.lightningkit.OpenChannelRequest
import cash.p.lightningkit.ports.LightningServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ldk.structs.Bolt11InvoiceDescription
import org.ldk.structs.ChannelDetails
import org.ldk.structs.ChannelManager
import org.ldk.structs.Description
import org.ldk.structs.EventHandler
import org.ldk.structs.Option_ThirtyTwoBytesZ
import org.ldk.structs.Option_u16Z
import org.ldk.structs.Option_u32Z
import org.ldk.structs.Option_u64Z
import org.ldk.structs.Result_Bolt11InvoiceSignOrCreationErrorZ
import org.ldk.structs.Result_DescriptionCreationErrorZ
import org.ldk.structs.Result_NoneAPIErrorZ
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The LDK-backed [LightningKit]. Phase 1 is receive-only: it can issue invoices, accept inbound
 * channels and claim payments, but cannot open channels or send (those throw).
 *
 * The node also implements [LdkEventSink] (it owns the invoice/payment state), wiring the event
 * handler to the durable [InvoiceRegistry] / [ReceivedPaymentLog] / [SpendableOutputStore].
 */
internal class LdkNode(
    private val config: LightningConfig,
    private val services: LightningServices,
) : LightningKit, LdkEventSink {

    private val _nodeState = MutableStateFlow<LightningNodeState>(LightningNodeState.Stopped)
    override val nodeState: StateFlow<LightningNodeState> = _nodeState.asStateFlow()

    private val _channels = MutableStateFlow<List<LightningChannel>>(emptyList())
    override val channels: StateFlow<List<LightningChannel>> = _channels.asStateFlow()

    private val _payments = MutableStateFlow<List<LightningPayment>>(emptyList())
    override val payments: StateFlow<List<LightningPayment>> = _payments.asStateFlow()

    private val invoiceRegistry = InvoiceRegistry(services.store)
    private val paymentLog = ReceivedPaymentLog(services.store)
    private val spendableOutputs = SpendableOutputStore(services.store)

    // Peers connected this session; reconnected on sync(). Not persisted — the app re-supplies them.
    private val knownPeers = CopyOnWriteArrayList<LightningPeer>()

    // Serializes start()/stop() so two concurrent calls can't assemble two nodes / listeners.
    private val lifecycleMutex = Mutex()

    // Assembled in start(); read from the background event thread, so published via @Volatile.
    @Volatile private var channelManager: ChannelManager? = null
    @Volatile private var peer: LdkPeer? = null
    @Volatile private var backgroundRunner: LdkBackgroundRunner? = null
    @Volatile private var chainListener: LdkChainSyncAdapter? = null

    override suspend fun start() = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            if (_nodeState.value is LightningNodeState.Running || _nodeState.value is LightningNodeState.Starting) {
                return@withLock
            }
            _nodeState.value = LightningNodeState.Starting

            var runner: LdkBackgroundRunner? = null
            var peerLayer: LdkPeer? = null
            var listener: LdkChainSyncAdapter? = null
            try {
                val bridge = LdkBridge(LdkBridgeFactory(services))
                val keys = buildKeysManager(config.nodeEntropy)
                val monitor = buildChainMonitor(bridge, keys)
                val routes = buildRouting(config.network.toLdkNetwork(), services.store, bridge, keys)
                val messageRouter = buildMessageRouter(routes.networkGraph, keys.as_EntropySource())
                val manager = LdkChannelManagerBuilder(config, services.store, bridge, keys, monitor, routes, messageRouter).build()
                val onion = buildOnionMessenger(bridge, keys, manager, messageRouter)
                peerLayer = buildPeer(bridge, keys, manager, monitor, onion)
                listener = LdkChainSyncAdapter(manager, monitor)
                val eventHandler = EventHandler.new_impl(LdkEventHandler(manager, this@LdkNode, services.logSink))

                // Sync-first, then run: bring chain state to the tip and subscribe to forward events
                // BEFORE starting the background event loop (upstream chain_sync_completed model), so the
                // loop never persists/acts on a not-yet-caught-up manager. best_block_updated stays
                // monotonic by running before addListener; offline confirmations for non-wallet watched
                // txs are not reconciled (SPV limit), recovered by the next block.
                services.chainSource.bestBlock?.let(listener::onBestBlockChanged)
                services.chainSource.addListener(listener)

                runner = LdkBackgroundRunner.start(
                    bridge, eventHandler, monitor, manager, onion, peerLayer.peerManager, routes.scorer, services.logSink,
                )

                channelManager = manager
                peer = peerLayer
                backgroundRunner = runner
                chainListener = listener

                refreshChannels()
                _payments.value = paymentLog.all().map(::toLightningPayment)
                _nodeState.value = LightningNodeState.Running(manager.get_our_node_id().toHexString())
            } catch (error: Throwable) {
                listener?.let(services.chainSource::removeListener)
                runner?.stop()
                peerLayer?.stop()
                clearAssembled()
                _nodeState.value = LightningNodeState.Failed(error.message ?: "Lightning node start failed", error)
                throw error
            }
        }
    }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            // Each teardown step is isolated so a failure in one (e.g. backgroundRunner.stop()) cannot
            // skip the others; the node always ends up cleared and Stopped.
            stopQuietly { chainListener?.let(services.chainSource::removeListener) }
            stopQuietly { backgroundRunner?.stop() }
            stopQuietly { peer?.stop() }
            clearAssembled()
            _nodeState.value = LightningNodeState.Stopped
        }
    }

    private inline fun stopQuietly(step: () -> Unit) {
        try {
            step()
        } catch (error: Throwable) {
            services.logSink.logSafely("Lightning node stop step failed: ${error.message}")
        }
    }

    override suspend fun sync() = withContext(Dispatchers.IO) {
        val listener = chainListener ?: return@withContext
        refreshChannels()
        services.chainSource.bestBlock?.let(listener::onBestBlockChanged)
        knownPeers.forEach(::reconnectQuietly)
    }

    override suspend fun connectPeer(peer: LightningPeer) {
        withContext(Dispatchers.IO) {
            requirePeer().connect(peer.nodeId.hexToByteArray(), peer.host, peer.port)
            knownPeers.addIfAbsent(peer)
        }
    }

    override suspend fun openChannel(request: OpenChannelRequest): LightningChannelId =
        throw UnsupportedOperationException("Opening channels is not supported in Phase 1 (receive-only).")

    override suspend fun closeChannel(channelId: LightningChannelId, force: Boolean) = withContext(Dispatchers.IO) {
        val manager = requireManager()
        val details = manager.list_channels().firstOrNull { it.get_channel_id().get_a().toHexString() == channelId.value }
            ?: throw IllegalArgumentException("Unknown channel ${channelId.value}")
        val counterparty = details.get_counterparty().get_node_id()
        val result = if (force) {
            manager.force_close_broadcasting_latest_txn(details.get_channel_id(), counterparty, "User requested force close")
        } else {
            manager.close_channel(details.get_channel_id(), counterparty)
        }
        if (result is Result_NoneAPIErrorZ.Result_NoneAPIErrorZ_Err) {
            throw IllegalStateException("Failed to close channel ${channelId.value}")
        }
        refreshChannels()
    }

    override suspend fun createInvoice(request: CreateInvoiceRequest): LightningInvoice = withContext(Dispatchers.IO) {
        val manager = requireManager()
        val description = (Description.of(request.description) as? Result_DescriptionCreationErrorZ.Result_DescriptionCreationErrorZ_OK)?.res
            ?: throw IllegalArgumentException("Invalid invoice description")
        val result = manager.create_bolt11_invoice(
            request.amountMsat?.let(Option_u64Z::some) ?: Option_u64Z.none(),
            Bolt11InvoiceDescription.direct(description),
            Option_u32Z.some(request.expirySeconds.toInt()),
            Option_u16Z.none(),
            // payment_hash = none: LDK generates and manages the preimage, which then arrives in
            // PaymentClaimable.purpose so we can claim.
            Option_ThirtyTwoBytesZ.none(),
        )
        val invoice = (result as? Result_Bolt11InvoiceSignOrCreationErrorZ.Result_Bolt11InvoiceSignOrCreationErrorZ_OK)?.res
            ?: throw IllegalStateException("Failed to create invoice")

        val paymentHash = invoice.payment_hash()
        val encoded = invoice.to_str()
        val expiresAtSeconds = invoice.duration_since_epoch() + invoice.expiry_time()
        // Durable BEFORE returning: otherwise we could hand the user a QR and, after a crash, be unable
        // to recognise the incoming payment as ours.
        invoiceRegistry.register(
            InvoiceRecord(
                paymentHashHex = paymentHash.toHexString(),
                encodedInvoice = encoded,
                amountMsat = request.amountMsat,
                expiresAtSeconds = expiresAtSeconds,
                paymentIdHex = null,
                status = InvoiceStatus.CREATED,
            ),
        )
        LightningInvoice(
            encoded = encoded,
            paymentHash = paymentHash,
            amountMsat = request.amountMsat,
            expiresAtSeconds = expiresAtSeconds,
        )
    }

    override suspend fun payInvoice(invoice: String): LightningPaymentId =
        throw UnsupportedOperationException("Paying invoices is not supported in Phase 1 (receive-only).")

    // region LdkEventSink

    override fun decideClaim(paymentHash: ByteArray, paymentId: ByteArray?, amountMsat: Long): ClaimDecision =
        invoiceRegistry.decide(paymentHash, paymentId, amountMsat)

    override fun onPaymentClaimed(paymentHash: ByteArray, paymentId: ByteArray?, amountMsat: Long): Boolean {
        // The durable fund-fact is the only thing that gates a replay.
        if (!paymentLog.record(paymentHash, paymentId, amountMsat, nowEpochSeconds())) return false
        // The payment is already durable, so everything below is best-effort: a failure here must NOT
        // trigger a replay (which would loop forever on a broken invoice/read path).
        try {
            invoiceRegistry.markClaimed(paymentHash, paymentId)
            _payments.value = paymentLog.all().map(::toLightningPayment)
        } catch (error: Throwable) {
            services.logSink.logSafely("onPaymentClaimed post-record update failed: ${error.message}")
        }
        return true
    }

    override fun onChannelsChanged() = refreshChannels()

    override fun persistSpendableOutputs(serializedDescriptors: List<ByteArray>): Boolean =
        spendableOutputs.persist(serializedDescriptors)

    // endregion

    private fun refreshChannels() {
        val manager = channelManager ?: return
        _channels.value = manager.list_channels().map(::toLightningChannel)
    }

    private fun reconnectQuietly(peer: LightningPeer) {
        try {
            this.peer?.connect(peer.nodeId.hexToByteArray(), peer.host, peer.port)
        } catch (error: Throwable) {
            services.logSink.logSafely("Reconnect to ${peer.nodeId} failed: ${error.message}")
        }
    }

    private fun toLightningChannel(details: ChannelDetails): LightningChannel {
        val fundingTxo = details.get_funding_txo()
        return LightningChannel(
            id = LightningChannelId(details.get_channel_id().get_a().toHexString()),
            state = if (details.get_is_channel_ready()) LightningChannelState.READY else LightningChannelState.PENDING,
            capacitySat = details.get_channel_value_satoshis(),
            // Capacities (not exact balances): they exclude reserves / in-flight HTLCs. Good enough for UI.
            localBalanceMsat = details.get_outbound_capacity_msat(),
            remoteBalanceMsat = details.get_inbound_capacity_msat(),
            counterpartyNodeId = details.get_counterparty().get_node_id().toHexString(),
            fundingOutPoint = fundingTxo?.let { LightningOutPoint(it.get_txid(), it.get_index().toUnsignedLong()) },
        )
    }

    private fun toLightningPayment(payment: ReceivedPayment): LightningPayment = LightningPayment(
        id = LightningPaymentId(payment.paymentIdHex ?: payment.paymentHashHex),
        paymentHash = payment.paymentHashHex.hexToByteArray(),
        status = LightningPaymentStatus.SUCCEEDED,
        amountMsat = payment.amountMsat,
        createdAtSeconds = payment.claimedAtSeconds,
        completedAtSeconds = payment.claimedAtSeconds,
    )

    private fun requireManager(): ChannelManager =
        channelManager ?: throw IllegalStateException("Lightning node is not running")

    private fun requirePeer(): LdkPeer =
        peer ?: throw IllegalStateException("Lightning node is not running")

    private fun clearAssembled() {
        channelManager = null
        peer = null
        backgroundRunner = null
        chainListener = null
    }
}
