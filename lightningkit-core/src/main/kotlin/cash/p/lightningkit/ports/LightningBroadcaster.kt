package cash.p.lightningkit.ports

interface LightningBroadcaster {
    fun broadcast(rawTransaction: ByteArray)
}
