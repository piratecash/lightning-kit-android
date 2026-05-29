package cash.p.lightningkit.ports

data class FundingRequest(
    val outputScript: ByteArray,
    val valueSat: Long,
    val feeRateSatPerKw: Long,
    val lockUntilBlockHeight: Int? = null,
)

data class FundingTransaction(
    val rawTransaction: ByteArray,
    val txId: ByteArray,
    val reservationId: String,
)

interface LightningFundingWallet {
    fun buildFundingTransaction(request: FundingRequest): FundingTransaction
    fun commitFundingTransaction(reservationId: String, txId: ByteArray)
    fun releaseFundingReservation(reservationId: String)
}
