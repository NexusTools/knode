package com.nexustools.knode.modules.console

import com.nexustools.knode.runtime.KNodeProcess

/**
 * Default global `console` singleton backed by [KNodeProcess.stdout] and [KNodeProcess.stderr].
 */
object KNodeConsole : Console(
    stdoutProvider = { KNodeProcess.stdout },
    stderrProvider = { KNodeProcess.stderr }
)
