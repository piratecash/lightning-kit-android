package cash.p.lightningkit.ldk

import org.ldk.batteries.NioPeerHandler
import org.ldk.structs.ChainMonitor
import org.ldk.structs.ChannelManager
import org.ldk.structs.IgnoringMessageHandler
import org.ldk.structs.KeysManager
import org.ldk.structs.OnionMessenger
import org.ldk.structs.PeerManager
import java.net.InetSocketAddress

/**
 * The LDK peer layer: a [PeerManager] wired to the node's message handlers and a [NioPeerHandler]
 * that runs the socket I/O on a background NIO thread.
 *
 * Phase 1 is receive-only: routing and custom handlers are [IgnoringMessageHandler] (no gossip — the
 * sender routes to us), the onion handler is the node's real but BOLT12-inert [OnionMessenger], and
 * the send-only handler is the [ChainMonitor]. A real gossip route handler becomes relevant in the
 * sending phase.
 *
 * Only outbound [connect]s are made (to our channel counterparty / LSP); no inbound listener is bound.
 */
internal class LdkPeer(
    val peerManager: PeerManager,
    private val nioPeerHandler: NioPeerHandler,
) {
    /** Connects outbound to a peer. Throws [java.io.IOException] if the TCP connection fails. */
    fun connect(nodeId: ByteArray, host: String, port: Int) {
        // NioPeerHandler documents an invalid node id as undefined behaviour, so validate up front.
        require(nodeId.size == NODE_ID_SIZE) {
            "node id must be a $NODE_ID_SIZE-byte compressed public key (got ${nodeId.size})"
        }
        require(port in 1..MAX_PORT) { "port must be in 1..$MAX_PORT (got $port)" }
        nioPeerHandler.connect(nodeId, InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
    }

    fun disconnect(nodeId: ByteArray) {
        nioPeerHandler.disconnect(nodeId)
    }

    /** Stops the background NIO networking thread. */
    fun stop() {
        nioPeerHandler.interrupt()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val NODE_ID_SIZE = 33
        const val MAX_PORT = 65535
    }
}

/** Builds the receive-only [LdkPeer]. Throws [java.io.IOException] if the NIO handler can't start. */
internal fun buildPeer(
    bridge: LdkBridge,
    keysManager: KeysManager,
    channelManager: ChannelManager,
    chainMonitor: ChainMonitor,
    onionMessenger: OnionMessenger,
): LdkPeer {
    val ignoring = IgnoringMessageHandler.of()
    val peerManager = PeerManager.of(
        channelManager.as_ChannelMessageHandler(),
        ignoring.as_RoutingMessageHandler(),
        // Same OnionMessenger instance the BackgroundProcessor drives, so onion messages reach it.
        onionMessenger.as_OnionMessageHandler(),
        ignoring.as_CustomMessageHandler(),
        // SendOnlyMessageHandler is implemented by ChainMonitor: it carries monitor-generated outbound
        // messages, so it must be the ChainMonitor, not an IgnoringMessageHandler.
        chainMonitor.as_SendOnlyMessageHandler(),
        nowEpochSecondsInt(),
        keysManager.as_EntropySource().get_secure_random_bytes(),
        bridge.logger,
        keysManager.as_NodeSigner(),
    )
    return LdkPeer(peerManager, NioPeerHandler(peerManager))
}
