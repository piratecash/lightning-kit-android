package cash.p.lightningkit.ldk

import org.ldk.structs.ChainMonitor
import org.ldk.structs.KeysManager
import org.ldk.structs.Option_FilterZ

/**
 * Builds the LDK [ChainMonitor] — the component that watches on-chain activity for channels.
 *
 * The chain source is wrapped in [Option_FilterZ.some] so LDK pre-filters relevant transactions and
 * outputs through our `Filter` (SPV/bloom) instead of fetching full blocks.
 *
 * `our_peerstorage_encryption_key` is taken from `NodeSigner.get_peer_storage_key()` of the SAME
 * [keysManager] the [org.ldk.structs.ChannelManager] uses. The key is deterministic from the node
 * seed, so both components derive an identical key — required to decrypt peer-storage backups. It
 * must never be set arbitrarily or changed after initialization.
 */
internal fun buildChainMonitor(bridge: LdkBridge, keysManager: KeysManager): ChainMonitor =
    ChainMonitor.of(
        Option_FilterZ.some(bridge.filter),
        bridge.broadcaster,
        bridge.logger,
        bridge.feeEstimator,
        bridge.persister,
        keysManager.as_EntropySource(),
        keysManager.as_NodeSigner().get_peer_storage_key(),
    )
