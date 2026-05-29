package cash.p.lightningkit.ports

data class LightningServices(
    val chainSource: LightningChainSource,
    val fundingWallet: LightningFundingWallet,
    val broadcaster: LightningBroadcaster,
    val feeProvider: LightningFeeProvider,
    val store: LightningStore,
    val logSink: LightningLogSink = LightningLogSink.NoOp,
)

fun interface LightningLogSink {
    fun log(message: String)

    data object NoOp : LightningLogSink {
        override fun log(message: String) = Unit
    }
}
