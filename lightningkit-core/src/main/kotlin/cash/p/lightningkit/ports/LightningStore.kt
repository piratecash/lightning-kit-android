package cash.p.lightningkit.ports

interface LightningStore {
    fun read(primaryNamespace: String, secondaryNamespace: String, key: String): ByteArray?
    fun write(primaryNamespace: String, secondaryNamespace: String, key: String, bytes: ByteArray)
    fun remove(primaryNamespace: String, secondaryNamespace: String, key: String)
    fun list(primaryNamespace: String, secondaryNamespace: String): List<String>
}
