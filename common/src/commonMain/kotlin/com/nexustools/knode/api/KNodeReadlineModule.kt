package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:readline` module contract for interactive line-buffered stream reading.
 */
interface KNodeReadlineModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.READLINE

    fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface
    fun clearLine(stream: KNodeWritable, dir: Int): Boolean
    fun clearScreenDown(stream: KNodeWritable): Boolean
    fun cursorTo(stream: KNodeWritable, x: Int, y: Int? = null): Boolean
    fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean
}
