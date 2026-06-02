package cash.p.lightningkit.ldk

import org.ldk.structs.ChannelManager
import org.ldk.structs.IgnoringMessageHandler
import org.ldk.structs.KeysManager
import org.ldk.structs.MessageRouter
import org.ldk.structs.OnionMessenger

/**
 * Builds the [OnionMessenger], mirroring LDK's official ChannelManagerConstructor wiring.
 *
 * Phase 1 does not implement BOLT12 / offers UX (the event handler ignores those events), but the
 * onion plumbing is wired the way LDK expects — offers and DNS-resolver handlers come from the
 * [channelManager], async-payments and custom handlers are ignored. The returned instance must be
 * used BOTH as the PeerManager's onion handler and the BackgroundProcessor's onion messenger.
 */
internal fun buildOnionMessenger(
    bridge: LdkBridge,
    keysManager: KeysManager,
    channelManager: ChannelManager,
    messageRouter: MessageRouter,
): OnionMessenger {
    val ignoring = IgnoringMessageHandler.of()
    return OnionMessenger.of(
        keysManager.as_EntropySource(),
        keysManager.as_NodeSigner(),
        bridge.logger,
        channelManager.as_NodeIdLookUp(),
        messageRouter,
        channelManager.as_OffersMessageHandler(),
        ignoring.as_AsyncPaymentsMessageHandler(),
        channelManager.as_DNSResolverMessageHandler(),
        ignoring.as_CustomOnionMessageHandler(),
    )
}
