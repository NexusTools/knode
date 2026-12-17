package com.nexustools.knode.modules.console

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.runtime.KNodeProcess

internal val defaultConsoleInstance: Console = Console(
    stdoutProvider = { KNodeProcess.stdout },
    stderrProvider = { KNodeProcess.stderr }
)

/**
 * Default global `console` singleton backed by [KNodeProcess.stdout] and [KNodeProcess.stderr]
 * or a registered JS/Node runtime.
 */
expect object KNodeConsole : KNodeConsoleModule {
    fun dir(obj: Any?, options: KNodeUtilInspectOptions = KNodeUtilInspectOptions())
    fun table(tabularData: Any?, properties: List<String>? = null)
}
