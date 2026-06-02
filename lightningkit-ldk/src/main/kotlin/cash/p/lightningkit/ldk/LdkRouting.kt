package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningStore
import org.ldk.enums.Network
import org.ldk.structs.DefaultRouter
import org.ldk.structs.KeysManager
import org.ldk.structs.MultiThreadedLockableScore
import org.ldk.structs.NetworkGraph
import org.ldk.structs.ProbabilisticScorer
import org.ldk.structs.ProbabilisticScoringDecayParameters
import org.ldk.structs.ProbabilisticScoringFeeParameters
import org.ldk.structs.Result_NetworkGraphDecodeErrorZ
import org.ldk.structs.Result_ProbabilisticScorerDecodeErrorZ

/**
 * The routing object graph: gossip [networkGraph], the [scorer] (a [MultiThreadedLockableScore] that
 * the router reads and the BackgroundProcessor persists/updates), and the [router].
 *
 * Phase 1 is receive-only and never finds routes itself, so an empty graph is fully sufficient; the
 * objects exist because [org.ldk.structs.ChannelManager] requires a router. Restoring the graph and
 * scorer from the store is therefore an optimisation for the later sending phase — it could be
 * dropped (always start fresh) without affecting receiving.
 */
internal class LdkRouting(
    val networkGraph: NetworkGraph,
    val scorer: MultiThreadedLockableScore,
    val router: DefaultRouter,
)

/**
 * Builds [LdkRouting], restoring the gossip graph and scorer from [store] when present and falling
 * back to fresh instances otherwise (including when persisted bytes fail to decode).
 */
internal fun buildRouting(
    network: Network,
    store: LightningStore,
    bridge: LdkBridge,
    keysManager: KeysManager,
): LdkRouting {
    val logger = bridge.logger
    val networkGraph = restorePersisted(
        read = { store.read(GRAPH_PRIMARY_NS, PERSIST_SECONDARY_NS, GRAPH_KEY) },
        decode = { bytes ->
            (NetworkGraph.read(bytes, logger) as? Result_NetworkGraphDecodeErrorZ.Result_NetworkGraphDecodeErrorZ_OK)?.res
        },
    ) ?: NetworkGraph.of(network, logger)

    val decayParams = ProbabilisticScoringDecayParameters.with_default()
    val probabilisticScorer = restorePersisted(
        read = { store.read(SCORER_PRIMARY_NS, PERSIST_SECONDARY_NS, SCORER_KEY) },
        decode = { bytes ->
            (ProbabilisticScorer.read(bytes, decayParams, networkGraph, logger) as? Result_ProbabilisticScorerDecodeErrorZ.Result_ProbabilisticScorerDecodeErrorZ_OK)?.res
        },
    ) ?: ProbabilisticScorer.of(decayParams, networkGraph, logger)
    val scorer = MultiThreadedLockableScore.of(probabilisticScorer.as_Score())

    val router = DefaultRouter.of(
        networkGraph,
        logger,
        keysManager.as_EntropySource(),
        scorer.as_LockableScore(),
        ProbabilisticScoringFeeParameters.with_default(),
    )
    return LdkRouting(networkGraph, scorer, router)
}

/**
 * Best-effort restore: returns null when bytes are absent, fail to decode, OR the store read throws.
 * The gossip graph and scorer are rebuildable, so a persistence error must never fail node startup —
 * the caller falls back to a fresh instance.
 */
private inline fun <T> restorePersisted(read: () -> ByteArray?, decode: (ByteArray) -> T?): T? = try {
    read()?.let(decode)
} catch (error: Throwable) {
    null
}

// Persistence locations, matching LDK's `lightning::util::persist` constants so the same keys are
// used by the BackgroundProcessor persister (step 9) that writes these objects back.
private const val GRAPH_PRIMARY_NS = ""
private const val SCORER_PRIMARY_NS = ""
private const val PERSIST_SECONDARY_NS = ""
private const val GRAPH_KEY = "network_graph"
private const val SCORER_KEY = "scorer"
