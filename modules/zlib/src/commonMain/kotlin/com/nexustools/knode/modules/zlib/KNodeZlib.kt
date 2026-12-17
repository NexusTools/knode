package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule

/**
 * Built-in `node:zlib` module implementation delegating to the host compression backend.
 */
expect object KNodeZlib : KNodeZlibModule
