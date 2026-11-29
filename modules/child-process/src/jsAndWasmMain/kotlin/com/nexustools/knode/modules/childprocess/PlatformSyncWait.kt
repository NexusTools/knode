package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import kotlinx.coroutines.CoroutineScope

internal actual fun <T> runChildSyncBlocking(block: suspend CoroutineScope.() -> T): T =
    throw KNodeUnsupportedCapabilityException(
        capability = "child_process",
        message = "Synchronous child_process blocking is delegated on JS/Wasm targets"
    )
