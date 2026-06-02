package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningLogSink
import org.ldk.structs.BackgroundProcessor
import org.ldk.structs.ChainMonitor
import org.ldk.structs.ChannelManager
import org.ldk.structs.EventHandler
import org.ldk.structs.GossipSync
import org.ldk.structs.MultiThreadedLockableScore
import org.ldk.structs.OnionMessenger
import org.ldk.structs.Option_WriteableScoreZ
import org.ldk.structs.PeerManager
import org.ldk.structs.Result_NoneIOErrorZ
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the running [BackgroundProcessor] (LDK's event loop + periodic persistence and timers) and a
 * thread-safe, idempotent [stop].
 *
 * In LDK 0.2 the processor persists the ChannelManager, network graph and scorer to the [kvStore]
 * itself, so no separate Persister is wired here. (ChannelMonitor persistence is still done by the
 * ChainMonitor's own Persist implementation, not by the background processor.)
 *
 * [BackgroundProcessor.stop] consumes the native handle (its pointer becomes 0), so it must run at
 * most once; the [AtomicBoolean] guard guarantees that even under concurrent shutdown.
 */
internal class LdkBackgroundRunner private constructor(
    private val processor: BackgroundProcessor,
    private val logSink: LightningLogSink,
) {
    private val stopped = AtomicBoolean(false)

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        val result = processor.stop()
        if (result is Result_NoneIOErrorZ.Result_NoneIOErrorZ_Err) {
            logSink.logSafely("BackgroundProcessor.stop() failed: ${result.err}")
        }
    }

    companion object {
        fun start(
            bridge: LdkBridge,
            eventHandler: EventHandler,
            chainMonitor: ChainMonitor,
            channelManager: ChannelManager,
            onionMessenger: OnionMessenger,
            peerManager: PeerManager,
            scorer: MultiThreadedLockableScore,
            logSink: LightningLogSink,
        ): LdkBackgroundRunner {
            val processor = BackgroundProcessor.start(
                bridge.kvStore,
                eventHandler,
                chainMonitor,
                channelManager,
                onionMessenger,
                GossipSync.none(),
                peerManager,
                // OutputSweeperSync: Phase 1 defers sweep; SpendableOutputs are persisted by the event handler.
                null,
                bridge.logger,
                Option_WriteableScoreZ.some(scorer.as_WriteableScore()),
            )
            return LdkBackgroundRunner(processor, logSink)
        }
    }
}
