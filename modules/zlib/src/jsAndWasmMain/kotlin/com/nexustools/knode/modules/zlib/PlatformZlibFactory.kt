package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule

internal actual fun createPlatformZlibModule(): KNodeZlibModule = JsDelegatingZlibModule()
