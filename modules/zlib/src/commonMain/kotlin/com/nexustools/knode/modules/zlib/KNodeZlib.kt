package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule

/**
 * Built-in `node:zlib` module implementation delegating to the host compression backend.
 */
object KNodeZlib : KNodeZlibModule by createPlatformZlibModule()
