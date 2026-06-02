package cash.p.lightningkit.ldk

/** Lowercase hex of the bytes (handles signed Kotlin bytes correctly). */
internal fun ByteArray.toHexString(): String =
    joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

/** Decodes a lowercase/uppercase hex string into bytes. */
internal fun String.hexToByteArray(): ByteArray {
    require(length % 2 == 0) { "hex string must have an even length (got $length)" }
    return ByteArray(length / 2) { i ->
        ((this[i * 2].digitToInt(16) shl 4) or this[i * 2 + 1].digitToInt(16)).toByte()
    }
}
