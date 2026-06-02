package cash.p.lightningkit.ldk

/** Current Unix time in whole seconds. */
internal fun nowEpochSeconds(): Long = System.currentTimeMillis() / MILLIS_PER_SECOND

/** Current Unix time in whole seconds, as the `int` timestamp several LDK constructors expect. */
internal fun nowEpochSecondsInt(): Int = nowEpochSeconds().toInt()

private const val MILLIS_PER_SECOND = 1000L
