package cash.p.lightningkit.ldk

import org.ldk.structs.Option_ThirtyTwoBytesZ

/** The 32-byte payload of an LDK optional, or null when absent. */
internal fun Option_ThirtyTwoBytesZ.bytesOrNull(): ByteArray? =
    (this as? Option_ThirtyTwoBytesZ.Some)?.some

/** Interprets a Kotlin (signed) Short as an unsigned 16-bit value (LDK uses u16 for output indexes). */
internal fun Short.toUnsignedLong(): Long = (toInt() and 0xFFFF).toLong()
