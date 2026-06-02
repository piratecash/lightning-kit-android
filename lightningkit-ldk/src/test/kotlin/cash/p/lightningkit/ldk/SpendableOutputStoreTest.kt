package cash.p.lightningkit.ldk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpendableOutputStoreTest {

    private val descriptorA = byteArrayOf(1, 2, 3)
    private val descriptorB = byteArrayOf(4, 5, 6)

    @Test
    fun persist_thenReload_keepsDescriptors() {
        val store = FakeLightningStore()
        assertTrue(SpendableOutputStore(store).persist(listOf(descriptorA, descriptorB)))

        // Persisting nothing new on a fresh instance must not drop the existing two.
        val reloaded = SpendableOutputStore(store)
        assertTrue(reloaded.persist(emptyList()))
        assertTrue(reloaded.persist(listOf(descriptorA))) // dedup; still A + B
        assertContainsExactlyAB(store)
    }

    @Test
    fun persist_duplicateDescriptor_isDedupedByContent() {
        val store = FakeLightningStore()
        val outputs = SpendableOutputStore(store)
        outputs.persist(listOf(descriptorA))
        outputs.persist(listOf(descriptorA)) // same content again
        outputs.persist(listOf(descriptorB))
        assertContainsExactlyAB(store)
    }

    @Test
    fun persist_storeWriteFails_returnsFalseWithoutLosingExisting() {
        val store = FakeLightningStore()
        SpendableOutputStore(store).persist(listOf(descriptorA))

        store.failWrites = true
        assertFalse(SpendableOutputStore(store).persist(listOf(descriptorB)))

        // The previously persisted descriptor is untouched.
        store.failWrites = false
        val persisted = store.read("spendable_outputs", "", "descriptors")!!.toString(Charsets.UTF_8)
        assertTrue(persisted.contains(descriptorA.toHexString()))
        assertFalse(persisted.contains(descriptorB.toHexString()))
    }

    private fun assertContainsExactlyAB(store: FakeLightningStore) {
        val saved = store.read("spendable_outputs", "", "descriptors")!!
            .toString(Charsets.UTF_8).split("\n").filter(String::isNotEmpty).toSet()
        assertTrue(saved == setOf(descriptorA.toHexString(), descriptorB.toHexString()))
    }
}
