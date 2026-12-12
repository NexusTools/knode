package com.nexustools.knode.daemon

/**
 * Canonical operation identifiers exchanged across [DaemonIpcBridge] over `knode:extensions:ipc`
 * and `knode:extensions:binarycodecs`.
 */
object DaemonIpcOp {
    const val PING: String = "daemon.ping"
    const val STATUS: String = "daemon.status"
    const val GET_LOGS: String = "daemon.logs.get"
    const val GET_CONFIG: String = "daemon.config.get"
    const val UPDATE_CONFIG: String = "daemon.config.update"
    const val TRIGGER_ACTION: String = "daemon.action.trigger"
    const val SHUTDOWN: String = "daemon.shutdown"
    const val EVENT_STATE: String = "daemon.event.state"
    const val EVENT_LOG: String = "daemon.event.log"
    const val EVENT_HEALTH: String = "daemon.event.health"
    const val EVENT_METRICS: String = "daemon.event.metrics"
}
