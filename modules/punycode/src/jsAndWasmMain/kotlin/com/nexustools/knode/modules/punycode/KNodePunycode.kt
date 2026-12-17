package com.nexustools.knode.modules.punycode

import com.nexustools.knode.api.KNodePunycodeModule
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:punycode` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultPunycodeModule].
 */
actual object KNodePunycode : KNodePunycodeModule {
    actual val ucs2: PunycodeUcs2
        get() = PunycodeUcs2

    private fun target(): KNodePunycodeModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.PUNYCODE)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.PUNYCODE)
        return if (loaded != null && loaded !== this) {
            loaded as KNodePunycodeModule
        } else {
            DefaultPunycodeModule
        }
    }

    override val version: String
        get() = target().version

    override fun decode(input: String): String = target().decode(input)
    override fun encode(input: String): String = target().encode(input)
    override fun toASCII(domain: String): String = target().toASCII(domain)
    override fun toUnicode(domain: String): String = target().toUnicode(domain)
}
