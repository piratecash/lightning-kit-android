package cash.p.lightningkit.ports

enum class LightningFeeTarget {
    MAXIMUM,
    URGENT_ON_CHAIN_SWEEP,
    MIN_ALLOWED_ANCHOR_CHANNEL_REMOTE,
    MIN_ALLOWED_NON_ANCHOR_CHANNEL_REMOTE,
    ANCHOR_CHANNEL,
    NON_ANCHOR_CHANNEL,
    CHANNEL_CLOSE_MINIMUM,
    OUTPUT_SPENDING,
    FALLBACK
}

interface LightningFeeProvider {
    fun estimatedSatPerKw(target: LightningFeeTarget): Int
}
