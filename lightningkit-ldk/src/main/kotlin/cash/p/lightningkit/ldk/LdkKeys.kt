package cash.p.lightningkit.ldk

import org.ldk.structs.KeysManager

/**
 * Builds the LDK [KeysManager] from the node's 32-byte seed.
 *
 * [nodeEntropy] is the LDK master seed: every node and channel key derives from it, and together with
 * the persisted ChannelMonitor state it is the only material needed to recover funds. It MUST be a
 * stable, securely-backed-up value derived from the wallet seed on a FIXED BIP-32 path — never the
 * BTC master key itself, and never regenerated; changing it invalidates every existing channel.
 *
 * `starting_time` is NOT part of key derivation — LDK only requires it to be unique per run (it seeds
 * ephemeral randomness), so the current wall-clock time is used and restarts keep the same keys.
 *
 * `v2_remote_key_derivation = true`: new channels use the LDK 0.2 static payment-key scheme; once a
 * channel has been opened with this enabled, the node MUST NOT be downgraded to an LDK version below
 * 0.2.
 */
internal fun buildKeysManager(nodeEntropy: ByteArray): KeysManager {
    require(nodeEntropy.size == SEED_SIZE_BYTES) {
        "nodeEntropy must be exactly $SEED_SIZE_BYTES bytes (got ${nodeEntropy.size})"
    }
    val nowMillis = System.currentTimeMillis()
    return KeysManager.of(
        nodeEntropy,
        nowMillis / MILLIS_PER_SECOND,
        ((nowMillis % MILLIS_PER_SECOND) * NANOS_PER_MILLI).toInt(),
        V2_REMOTE_KEY_DERIVATION,
    )
}

private const val SEED_SIZE_BYTES = 32
private const val MILLIS_PER_SECOND = 1000L
private const val NANOS_PER_MILLI = 1_000_000L
private const val V2_REMOTE_KEY_DERIVATION = true
