package cash.p.lightningkit.ldk

import cash.p.lightningkit.LightningOutPoint
import cash.p.lightningkit.ports.LightningBroadcaster
import cash.p.lightningkit.ports.LightningChainSource
import cash.p.lightningkit.ports.LightningFeeProvider
import cash.p.lightningkit.ports.LightningFeeTarget
import cash.p.lightningkit.ports.LightningLogSink
import cash.p.lightningkit.ports.LightningServices
import cash.p.lightningkit.ports.LightningStore
import org.ldk.enums.ChannelMonitorUpdateStatus
import org.ldk.enums.ConfirmationTarget
import org.ldk.enums.IOError
import org.ldk.structs.BroadcasterInterface
import org.ldk.structs.ChannelMonitor
import org.ldk.structs.ChannelMonitorUpdate
import org.ldk.structs.FeeEstimator
import org.ldk.structs.Filter
import org.ldk.structs.KVStoreSync
import org.ldk.structs.Logger
import org.ldk.structs.MonitorName
import org.ldk.structs.Persist
import org.ldk.structs.Record
import org.ldk.structs.Result_CVec_StrZIOErrorZ
import org.ldk.structs.Result_CVec_u8ZIOErrorZ
import org.ldk.structs.Result_NoneIOErrorZ
import org.ldk.structs.TwoTuple_ChannelIdu64Z
import org.ldk.structs.WatchedOutput

class LdkBridgeFactory(
    private val services: LightningServices,
) {
    fun filter(): Filter = Filter.new_impl(LdkFilter(services.chainSource))
    fun broadcaster(): BroadcasterInterface = BroadcasterInterface.new_impl(LdkBroadcaster(services.broadcaster))
    fun feeEstimator(): FeeEstimator = FeeEstimator.new_impl(LdkFeeEstimator(services.feeProvider))
    fun logger(): Logger = Logger.new_impl(LdkLogger(services.logSink))
    fun kvStore(): KVStoreSync = KVStoreSync.new_impl(LdkKvStore(services.store))
    fun persister(): Persist = Persist.new_impl(LdkPersister(services.store, services.logSink))
}

private class LdkFilter(
    private val chainSource: LightningChainSource,
) : Filter.FilterInterface {
    override fun register_tx(txid: ByteArray, script_pubkey: ByteArray) {
        chainSource.registerTx(txid, script_pubkey)
    }

    override fun register_output(output: WatchedOutput) {
        val outPoint = output.get_outpoint()
        chainSource.registerOutput(
            outPoint = LightningOutPoint(
                txId = outPoint.get_txid(),
                outputIndex = outPoint.get_index().toUnsignedLong(),
            ),
            scriptPubKey = output.get_script_pubkey(),
            blockHash = output.get_block_hash().bytesOrNull(),
        )
    }
}

private class LdkBroadcaster(
    private val broadcaster: LightningBroadcaster,
) : BroadcasterInterface.BroadcasterInterfaceInterface {
    override fun broadcast_transactions(txs: Array<out ByteArray>?) {
        checkNotNull(txs) { "LDK requested broadcast with null transaction array" }
            .forEach(broadcaster::broadcast)
    }
}

private class LdkFeeEstimator(
    private val feeProvider: LightningFeeProvider,
) : FeeEstimator.FeeEstimatorInterface {
    override fun get_est_sat_per_1000_weight(confirmationTarget: ConfirmationTarget?): Int {
        return feeProvider.estimatedSatPerKw(confirmationTarget.toLightningFeeTarget())
    }
}

private class LdkLogger(
    private val logSink: LightningLogSink,
) : Logger.LoggerInterface {
    override fun log(record: Record?) {
        record?.get_args()?.let(logSink::log)
    }
}

private class LdkKvStore(
    private val store: LightningStore,
) : KVStoreSync.KVStoreSyncInterface {
    override fun read(
        primaryNamespace: String,
        secondaryNamespace: String,
        key: String,
    ): Result_CVec_u8ZIOErrorZ {
        return try {
            store.read(primaryNamespace, secondaryNamespace, key)
                ?.let(Result_CVec_u8ZIOErrorZ::ok)
                ?: Result_CVec_u8ZIOErrorZ.err(IOError.LDKIOError_NotFound)
        } catch (error: Throwable) {
            Result_CVec_u8ZIOErrorZ.err(IOError.LDKIOError_Other)
        }
    }

    override fun write(
        primaryNamespace: String,
        secondaryNamespace: String,
        key: String,
        bytes: ByteArray,
    ): Result_NoneIOErrorZ {
        return try {
            store.write(primaryNamespace, secondaryNamespace, key, bytes)
            Result_NoneIOErrorZ.ok()
        } catch (error: Throwable) {
            Result_NoneIOErrorZ.err(IOError.LDKIOError_Other)
        }
    }

    override fun remove(
        primaryNamespace: String,
        secondaryNamespace: String,
        key: String,
        lazy: Boolean,
    ): Result_NoneIOErrorZ {
        return try {
            store.remove(primaryNamespace, secondaryNamespace, key)
            Result_NoneIOErrorZ.ok()
        } catch (error: Throwable) {
            Result_NoneIOErrorZ.err(IOError.LDKIOError_Other)
        }
    }

    override fun list(primaryNamespace: String, secondaryNamespace: String): Result_CVec_StrZIOErrorZ {
        return try {
            Result_CVec_StrZIOErrorZ.ok(store.list(primaryNamespace, secondaryNamespace).toTypedArray())
        } catch (error: Throwable) {
            Result_CVec_StrZIOErrorZ.err(IOError.LDKIOError_Other)
        }
    }
}

private class LdkPersister(
    private val store: LightningStore,
    private val logSink: LightningLogSink,
) : Persist.PersistInterface {
    override fun persist_new_channel(name: MonitorName?, data: ChannelMonitor?): ChannelMonitorUpdateStatus {
        return persist(name, data)
    }

    override fun update_persisted_channel(
        name: MonitorName?,
        update: ChannelMonitorUpdate?,
        data: ChannelMonitor?,
    ): ChannelMonitorUpdateStatus {
        return persist(name, data)
    }

    override fun archive_persisted_channel(name: MonitorName?) {
        try {
            name?.to_str()?.let { store.remove(CHANNEL_MONITOR_NAMESPACE, "", it) }
        } catch (error: Throwable) {
            logSink.log("Failed to archive channel monitor ${name?.to_str()}: ${error.message}")
        }
    }

    override fun get_and_clear_completed_updates(): Array<TwoTuple_ChannelIdu64Z> = emptyArray()

    private fun persist(name: MonitorName?, data: ChannelMonitor?): ChannelMonitorUpdateStatus {
        val monitorName = name?.to_str()
        val monitorBytes = data?.write()
        if (monitorName == null || monitorBytes == null) {
            return ChannelMonitorUpdateStatus.LDKChannelMonitorUpdateStatus_UnrecoverableError
        }

        return try {
            store.write(CHANNEL_MONITOR_NAMESPACE, "", monitorName, monitorBytes)
            ChannelMonitorUpdateStatus.LDKChannelMonitorUpdateStatus_Completed
        } catch (error: Throwable) {
            logSink.log("Failed to persist channel monitor $monitorName: ${error.message}")
            ChannelMonitorUpdateStatus.LDKChannelMonitorUpdateStatus_UnrecoverableError
        }
    }
}

private fun ConfirmationTarget?.toLightningFeeTarget(): LightningFeeTarget {
    return when (this) {
        ConfirmationTarget.LDKConfirmationTarget_MaximumFeeEstimate -> LightningFeeTarget.MAXIMUM
        ConfirmationTarget.LDKConfirmationTarget_UrgentOnChainSweep -> LightningFeeTarget.URGENT_ON_CHAIN_SWEEP
        ConfirmationTarget.LDKConfirmationTarget_MinAllowedAnchorChannelRemoteFee -> LightningFeeTarget.MIN_ALLOWED_ANCHOR_CHANNEL_REMOTE
        ConfirmationTarget.LDKConfirmationTarget_MinAllowedNonAnchorChannelRemoteFee -> LightningFeeTarget.MIN_ALLOWED_NON_ANCHOR_CHANNEL_REMOTE
        ConfirmationTarget.LDKConfirmationTarget_AnchorChannelFee -> LightningFeeTarget.ANCHOR_CHANNEL
        ConfirmationTarget.LDKConfirmationTarget_NonAnchorChannelFee -> LightningFeeTarget.NON_ANCHOR_CHANNEL
        ConfirmationTarget.LDKConfirmationTarget_ChannelCloseMinimum -> LightningFeeTarget.CHANNEL_CLOSE_MINIMUM
        ConfirmationTarget.LDKConfirmationTarget_OutputSpendingFee -> LightningFeeTarget.OUTPUT_SPENDING
        null -> LightningFeeTarget.FALLBACK
    }
}

// LDK-canonical monitor location. UtilMethods.read_channel_monitors lists exactly
// CHANNEL_MONITOR_PERSISTENCE_PRIMARY_NAMESPACE ("monitors") + secondary "" and validates that each
// stored key equals the monitor's persistence_key(); persisting anywhere else makes channels silently
// unrecoverable on restart. The key is MonitorName.to_str() (== ChannelMonitor.persistence_key()),
// which is already filesystem-safe (funding-outpoint `<txid>_<index>` for v1, channel_id for v2).
private const val CHANNEL_MONITOR_NAMESPACE = "monitors"
