package cash.p.lightningkit.ldk

import cash.p.lightningkit.LightningConfig
import cash.p.lightningkit.ports.LightningStore
import org.ldk.enums.ChannelMonitorUpdateStatus
import org.ldk.structs.ChainMonitor
import org.ldk.structs.ChannelManager
import org.ldk.structs.ChannelMonitor
import org.ldk.structs.KeysManager
import org.ldk.structs.MessageRouter
import org.ldk.structs.Result_C2Tuple_ThirtyTwoBytesChannelManagerZDecodeErrorZ
import org.ldk.structs.Result_CVec_C2Tuple_ThirtyTwoBytesChannelMonitorZZIOErrorZ
import org.ldk.structs.Result_ChannelMonitorUpdateStatusNoneZ
import org.ldk.structs.UserConfig
import org.ldk.structs.UtilMethods

/**
 * Builds the LDK [ChannelManager], restoring persisted channel state when present.
 *
 * - **First start** (no persisted manager blob): a fresh manager is created from
 *   [LightningConfig]'s current best block.
 * - **Restart**: every ChannelMonitor is loaded from the store, the manager is decoded together with
 *   them, and each monitor is re-registered with [chainMonitor] so on-chain events keep reaching it.
 *
 * ## Fund-safety: restore failures are FATAL, not best-effort
 * Unlike the gossip graph / scorer (rebuildable, so their restore is best-effort), a failure to read
 * or decode the persisted manager or monitors MUST abort startup (it throws). Silently falling back
 * to a fresh manager while channels exist would make the node forget those channels and risk funds.
 * A `null` manager blob is the ONLY non-error "no state" case — a genuine first start.
 *
 * Bringing the restored manager and monitors up to the chain tip (the initial Confirm catch-up) is
 * the node start sequence's responsibility, not this builder's.
 */
internal class LdkChannelManagerBuilder(
    private val config: LightningConfig,
    private val store: LightningStore,
    private val bridge: LdkBridge,
    private val keysManager: KeysManager,
    private val chainMonitor: ChainMonitor,
    private val routing: LdkRouting,
    private val messageRouter: MessageRouter,
) {
    private val userConfig: UserConfig = UserConfig.with_default().apply {
        // Receive-oriented: let counterparties open inbound channels to us (inbound liquidity).
        // Auto-accept keeps the event loop simple; a manual-accept policy (e.g. trusted-LSP only) is
        // a later enhancement that would also add OpenChannelRequest handling to the event handler.
        set_accept_inbound_channels(true)
        // Phase 1 is explicitly NON-anchor. Anchor channels would require a BumpTransactionEventHandler
        // (fee-bumping on force-close), manual inbound accept, and reserve/funding management. The LDK
        // default is already false but documented as "likely to change to true", so we pin it.
        val handshakeConfig = get_channel_handshake_config()
        handshakeConfig.set_negotiate_anchors_zero_fee_htlc_tx(false)
        handshakeConfig.set_negotiate_anchor_zero_fee_commitments(false)
        set_channel_handshake_config(handshakeConfig)
    }
    private val watch = chainMonitor.as_Watch()

    fun build(): ChannelManager {
        val monitors = loadMonitors()
        val managerBytes = store.read(PRIMARY_NS, SECONDARY_NS, MANAGER_KEY)
        return when {
            managerBytes != null -> restore(managerBytes, monitors)
            monitors.isEmpty() -> fresh()
            // Manager blob is gone but monitors persist => corrupted state, NOT a first start. Starting
            // fresh here would make the node forget live channels and risk their funds.
            else -> error(
                "ChannelManager state is missing but ${monitors.size} persisted ChannelMonitor(s) exist " +
                    "— refusing to start fresh and risk channel funds.",
            )
        }
    }

    private fun fresh(): ChannelManager = ChannelManager.of(
        bridge.feeEstimator,
        watch,
        bridge.broadcaster,
        routing.router.as_Router(),
        messageRouter,
        bridge.logger,
        keysManager.as_EntropySource(),
        keysManager.as_NodeSigner(),
        keysManager.as_SignerProvider(),
        userConfig,
        config.toChainParameters(),
        nowEpochSecondsInt(),
    )

    private fun restore(managerBytes: ByteArray, monitors: Array<ChannelMonitor>): ChannelManager {
        val result = UtilMethods.C2Tuple_ThirtyTwoBytesChannelManagerZ_read(
            managerBytes,
            keysManager.as_EntropySource(),
            keysManager.as_NodeSigner(),
            keysManager.as_SignerProvider(),
            bridge.feeEstimator,
            watch,
            bridge.broadcaster,
            routing.router.as_Router(),
            messageRouter,
            bridge.logger,
            userConfig,
            monitors,
        )
        val decoded = (result as? Result_C2Tuple_ThirtyTwoBytesChannelManagerZDecodeErrorZ.Result_C2Tuple_ThirtyTwoBytesChannelManagerZDecodeErrorZ_OK)
            ?: error("Failed to decode persisted ChannelManager")

        // Re-register each monitor so the ChainMonitor resumes watching its channel on-chain.
        monitors.forEach(::reWatch)
        return decoded.res.get_b()
    }

    private fun reWatch(monitor: ChannelMonitor) {
        val result = watch.watch_channel(monitor.channel_id(), monitor)
        val ok = (result as? Result_ChannelMonitorUpdateStatusNoneZ.Result_ChannelMonitorUpdateStatusNoneZ_OK)
            ?: error("watch_channel returned Err while re-watching a ChannelMonitor on restore")
        // Our persister is synchronous, so a successful re-watch must complete immediately. Anything
        // else (UnrecoverableError, or an unexpected InProgress) means the monitor is not safely
        // watched — fail startup rather than risk missing an on-chain event for a live channel.
        check(ok.res == ChannelMonitorUpdateStatus.LDKChannelMonitorUpdateStatus_Completed) {
            "watch_channel did not complete synchronously on restore (status=${ok.res})"
        }
    }

    private fun loadMonitors(): Array<ChannelMonitor> {
        val result = UtilMethods.read_channel_monitors(
            bridge.kvStore,
            keysManager.as_EntropySource(),
            keysManager.as_SignerProvider(),
        )
        val ok = (result as? Result_CVec_C2Tuple_ThirtyTwoBytesChannelMonitorZZIOErrorZ.Result_CVec_C2Tuple_ThirtyTwoBytesChannelMonitorZZIOErrorZ_OK)
            ?: error("Failed to read persisted ChannelMonitors")
        return ok.res.map { it.get_b() }.toTypedArray()
    }

    private companion object {
        const val PRIMARY_NS = ""
        const val SECONDARY_NS = ""
        const val MANAGER_KEY = "manager"
    }
}
