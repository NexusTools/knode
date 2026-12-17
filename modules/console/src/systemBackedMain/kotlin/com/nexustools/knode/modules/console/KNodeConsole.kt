package com.nexustools.knode.modules.console

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.model.KNodeUtilInspectOptions

/**
 * Native/JVM `node:console` implementation backed by [Console].
 */
actual object KNodeConsole : KNodeConsoleModule by defaultConsoleInstance {
    actual fun dir(obj: Any?, options: KNodeUtilInspectOptions) =
        defaultConsoleInstance.dir(obj, options)

    actual fun table(tabularData: Any?, properties: List<String>?) =
        defaultConsoleInstance.table(tabularData, properties)
}
