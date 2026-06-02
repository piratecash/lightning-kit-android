package cash.p.lightningkit.ldk

import cash.p.lightningkit.LightningConfig
import cash.p.lightningkit.LightningKit
import cash.p.lightningkit.LightningKitFactory
import cash.p.lightningkit.ports.LightningServices

/** Builds the LDK-backed [LightningKit]. */
class LdkNodeFactory : LightningKitFactory {
    override fun create(config: LightningConfig, services: LightningServices): LightningKit =
        LdkNode(config, services)
}
