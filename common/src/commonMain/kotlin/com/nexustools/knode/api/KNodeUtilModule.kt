package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:util` module contract for formatting, inspection, deep equality, and text codecs.
 */
interface KNodeUtilModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.UTIL

    fun format(format: String, vararg args: Any?): String
    fun inspect(value: Any?, options: KNodeUtilInspectOptions = KNodeUtilInspectOptions()): String
    fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean
    fun getSystemErrorName(err: Int): String
    fun getSystemErrorMap(): Map<Int, Pair<String, String>>
    fun createTextDecoder(label: String = "utf-8", fatal: Boolean = false, ignoreBOM: Boolean = false): KNodeTextDecoder
    fun createTextEncoder(): KNodeTextEncoder
    fun stripVTControlCharacters(str: String): String
}
