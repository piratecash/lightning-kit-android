package cash.p.lightningkit.ldk

import org.ldk.structs.DefaultMessageRouter
import org.ldk.structs.EntropySource
import org.ldk.structs.MessageRouter
import org.ldk.structs.NetworkGraph

/**
 * The shared [MessageRouter]. A single instance must back both the ChannelManager and the
 * OnionMessenger so onion-message routing is consistent across the node.
 */
internal fun buildMessageRouter(networkGraph: NetworkGraph, entropySource: EntropySource): MessageRouter =
    DefaultMessageRouter.of(networkGraph, entropySource).as_MessageRouter()
