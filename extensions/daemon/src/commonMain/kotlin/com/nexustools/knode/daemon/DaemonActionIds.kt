package com.nexustools.knode.daemon

/**
 * Canonical action identifiers exchanged across [DaemonIpcBridge] and tray/UI controllers.
 */
object DaemonActionIds {
    const val START: String = "daemon.tray.start"
    const val STOP: String = "daemon.tray.stop"
    const val RESTART: String = "daemon.tray.restart"
    const val OPEN_DASHBOARD: String = "daemon.tray.openDashboard"
    const val OPEN_SETTINGS: String = "daemon.tray.openSettings"
    const val VIEW_LOGS: String = "daemon.tray.viewLogs"
    const val QUIT: String = "daemon.tray.quit"
}
