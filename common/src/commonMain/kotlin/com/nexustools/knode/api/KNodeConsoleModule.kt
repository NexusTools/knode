package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:console` module contract for structured diagnostic logging.
 */
interface KNodeConsoleModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.CONSOLE

    fun log(vararg args: Any?)
    fun info(vararg args: Any?)
    fun warn(vararg args: Any?)
    fun error(vararg args: Any?)
    fun debug(vararg args: Any?)
    fun trace(vararg args: Any?)
    fun assert(condition: Boolean, vararg args: Any?)
    fun time(label: String = "default")
    fun timeLog(label: String = "default", vararg args: Any?)
    fun timeEnd(label: String = "default")
    fun count(label: String = "default")
    fun countReset(label: String = "default")
    fun group(vararg labels: Any?)
    fun groupEnd()
    fun clear()
    fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable = stdout): KNodeConsoleModule
}
