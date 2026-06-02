package cash.p.lightningkit.ldk

import cash.p.lightningkit.ports.LightningLogSink

/** Logs without ever throwing — a failing log sink must not break event handling or shutdown. */
internal fun LightningLogSink.logSafely(message: String) {
    try {
        log(message)
    } catch (ignored: Throwable) {
        // A failing log sink must never break the caller.
    }
}
