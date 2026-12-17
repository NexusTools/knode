package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule

/**
 * Built-in `node:cluster` module orchestrating primary/worker processes and IPC lifecycle.
 */
expect object KNodeCluster : KNodeClusterModule {
    internal fun isNativeBackend(): Boolean
}
