package com.nexustools.knode.modules.console

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:console` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [Console].
 */
actual object KNodeConsole : KNodeConsoleModule {
    private fun target(): KNodeConsoleModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.CONSOLE)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.CONSOLE)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeConsoleModule
        } else {
            defaultConsoleInstance
        }
    }

    override fun log(vararg args: Any?) = target().log(*args)
    override fun info(vararg args: Any?) = target().info(*args)
    override fun warn(vararg args: Any?) = target().warn(*args)
    override fun error(vararg args: Any?) = target().error(*args)
    override fun debug(vararg args: Any?) = target().debug(*args)
    override fun trace(vararg args: Any?) = target().trace(*args)
    override fun assert(condition: Boolean, vararg args: Any?) = target().assert(condition, *args)
    override fun time(label: String) = target().time(label)
    override fun timeLog(label: String, vararg args: Any?) = target().timeLog(label, *args)
    override fun timeEnd(label: String) = target().timeEnd(label)
    override fun count(label: String) = target().count(label)
    override fun countReset(label: String) = target().countReset(label)
    override fun group(vararg labels: Any?) = target().group(*labels)
    override fun groupEnd() = target().groupEnd()
    override fun clear() = target().clear()
    override fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable): KNodeConsoleModule =
        target().createConsole(stdout, stderr)

    actual fun dir(obj: Any?, options: KNodeUtilInspectOptions) =
        defaultConsoleInstance.dir(obj, options)

    actual fun table(tabularData: Any?, properties: List<String>?) =
        defaultConsoleInstance.table(tabularData, properties)
}
