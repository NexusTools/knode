package com.nexustools.knode.modules.v8

/**
 * SPI hook for applying V8 runtime flags passed via [KNodeV8.setFlagsFromString].
 */
interface KNodeV8FlagsHook {
    fun setFlagsFromString(flags: String)
}
