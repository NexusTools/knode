package com.nexustools.knode.opc.internal

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.modules.zlib.KNodeZlib
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal object KNodeModuleAccess {
    val logger: NullLogger = NullLogger("opc")

    val zlib: KNodeZlibModule
        get() = (KNodeModuleRegistry.getOrNull(KNodeModuleId.ZLIB) as? KNodeZlibModule) ?: KNodeZlib

    val fs: KNodeFsModule
        get() = (KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule) ?: KNodeFs

    val path: KNodePathModule
        get() = (KNodeModuleRegistry.getOrNull(KNodeModuleId.PATH) as? KNodePathModule) ?: KNodePath
}
