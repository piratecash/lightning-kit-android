package cash.p.lightningkit.ldk

object LdkLibraryInfo {
    val javaBindingsVersion: String
        get() = org.ldk.impl.version.get_ldk_java_bindings_version()
}
