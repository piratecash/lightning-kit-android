package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningStore
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Durable store of `SpendableOutputDescriptor`s — funds recoverable from closed channels, kept until
 * a later phase builds and broadcasts a sweep transaction.
 *
 * Descriptors are kept as a single content-addressed set under one key (so a replayed
 * SpendableOutputs event de-duplicates instead of appending), persisted as newline-separated hex.
 * [persist] returns false if it could not be saved, so the event handler replays rather than dropping
 * the funds.
 */
internal class SpendableOutputStore(private val store: LightningStore) {

    private val lock = ReentrantLock()

    fun persist(descriptors: List<ByteArray>): Boolean = lock.withLock {
        try {
            val all = readAll().toMutableSet()
            all.addAll(descriptors.map { it.toHexString() })
            store.write(NAMESPACE, SECONDARY, KEY, all.joinToString("\n").toByteArray(Charsets.UTF_8))
            true
        } catch (error: Throwable) {
            false
        }
    }

    private fun readAll(): Set<String> =
        store.read(NAMESPACE, SECONDARY, KEY)
            ?.let { String(it, Charsets.UTF_8).split("\n").filter(String::isNotEmpty).toSet() }
            ?: emptySet()

    private companion object {
        const val NAMESPACE = "spendable_outputs"
        const val SECONDARY = ""
        const val KEY = "descriptors"
    }
}
