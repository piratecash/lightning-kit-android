package cash.p.lightningkit.ldk

import cash.p.lightningkit.LightningBlock
import cash.p.lightningkit.LightningConfig
import cash.p.lightningkit.LightningNetwork
import org.ldk.enums.Currency
import org.ldk.enums.Network
import org.ldk.structs.BestBlock
import org.ldk.structs.ChainParameters

/**
 * Maps lightning-kit configuration types to their LDK equivalents.
 *
 * [LightningNetwork.TESTNET] maps to LDK's classic testnet3 (the network bitcoin-kit syncs); LDK's
 * separate testnet4 is intentionally not used.
 */
internal fun LightningNetwork.toLdkNetwork(): Network = when (this) {
    LightningNetwork.MAINNET -> Network.LDKNetwork_Bitcoin
    LightningNetwork.TESTNET -> Network.LDKNetwork_Testnet3
    LightningNetwork.SIGNET -> Network.LDKNetwork_Signet
    LightningNetwork.REGTEST -> Network.LDKNetwork_Regtest
}

/** The BOLT11 invoice currency for this network. */
internal fun LightningNetwork.toLdkCurrency(): Currency = when (this) {
    LightningNetwork.MAINNET -> Currency.LDKCurrency_Bitcoin
    LightningNetwork.TESTNET -> Currency.LDKCurrency_BitcoinTestnet
    LightningNetwork.SIGNET -> Currency.LDKCurrency_Signet
    LightningNetwork.REGTEST -> Currency.LDKCurrency_Regtest
}

internal fun LightningBlock.toBestBlock(): BestBlock = BestBlock.of(hash, height)

/** LDK [ChainParameters] describing the network and the node's current best block. */
internal fun LightningConfig.toChainParameters(): ChainParameters =
    ChainParameters.of(network.toLdkNetwork(), currentBlock.toBestBlock())
