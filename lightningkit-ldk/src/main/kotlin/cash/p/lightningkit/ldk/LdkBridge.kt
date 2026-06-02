package cash.p.lightningkit.ldk

import org.ldk.structs.BroadcasterInterface
import org.ldk.structs.FeeEstimator
import org.ldk.structs.Filter
import org.ldk.structs.KVStoreSync
import org.ldk.structs.Logger
import org.ldk.structs.Persist

/**
 * Single shared instances of the LDK service handles produced by [LdkBridgeFactory].
 *
 * Each factory method allocates a NEW LDK wrapper on every call, so they are created exactly once
 * here and shared across the whole node object graph (ChainMonitor, ChannelManager, PeerManager,
 * BackgroundProcessor, ...). In particular [filter] is created once, keeping a single owner of the
 * underlying chain source / `chainEventListener`.
 */
internal class LdkBridge(factory: LdkBridgeFactory) {
    val filter: Filter = factory.filter()
    val broadcaster: BroadcasterInterface = factory.broadcaster()
    val feeEstimator: FeeEstimator = factory.feeEstimator()
    val logger: Logger = factory.logger()
    val kvStore: KVStoreSync = factory.kvStore()
    val persister: Persist = factory.persister()
}
