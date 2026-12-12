package com.nexustools.knode.daemon

/**
 * Canonical process exit codes shared between daemon hosts and supervisors.
 */
object DaemonExitCodes {
    const val OK: Int = 0
    const val CONFIG_ERROR: Int = 64
    const val IPC_BIND_FAILED: Int = 69
    const val CRASH: Int = 70
    const val FATAL: Int = 71
    const val ALREADY_RUNNING: Int = 75

    fun describe(code: Int): String = when (code) {
        OK -> "Exited cleanly (OK)"
        CONFIG_ERROR -> "Configuration or launch contract error (EX_USAGE=$CONFIG_ERROR)"
        IPC_BIND_FAILED -> "Failed to bind daemon IPC endpoint (EX_UNAVAILABLE=$IPC_BIND_FAILED)"
        CRASH -> "Daemon software crash (EX_SOFTWARE=$CRASH)"
        FATAL -> "Fatal daemon error ($FATAL)"
        ALREADY_RUNNING -> "Daemon instance already running (EX_TEMPFAIL=$ALREADY_RUNNING)"
        else -> "Exited with code $code"
    }
}
