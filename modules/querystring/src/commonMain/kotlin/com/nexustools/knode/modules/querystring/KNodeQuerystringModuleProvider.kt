package com.nexustools.knode.modules.querystring

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeQuerystring] for `node:querystring`.
 */
object KNodeQuerystringModuleProvider : KNodeBuiltinModuleProvider<KNodeQuerystringModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.QUERYSTRING

    override fun create(): KNodeQuerystringModule = KNodeQuerystring
}
