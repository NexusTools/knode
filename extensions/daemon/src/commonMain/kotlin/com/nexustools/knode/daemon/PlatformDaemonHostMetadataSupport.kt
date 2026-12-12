package com.nexustools.knode.daemon

/**
 * Platform helper writing and clearing atomic runtime metadata (`daemon.pid`, `daemon.status.json`)
 * when a [DaemonHost] starts with a non-blank `runtimeDir`.
 */
internal expect object PlatformDaemonHostMetadataSupport {
    fun writeMetadata(
        contract: DaemonLaunchContract,
        resolvedEndpoint: String,
        state: DaemonLifecycleState
    )

    fun clearMetadata(contract: DaemonLaunchContract)
}
