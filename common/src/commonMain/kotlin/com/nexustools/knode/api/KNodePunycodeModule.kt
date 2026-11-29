package com.nexustools.knode.api

import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:punycode` module contract for RFC 3492 / IDNA encoding and decoding.
 */
interface KNodePunycodeModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.PUNYCODE

    val version: String

    fun decode(input: String): String
    fun encode(input: String): String
    fun toASCII(domain: String): String
    fun toUnicode(domain: String): String
}
