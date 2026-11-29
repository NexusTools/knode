package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule

internal actual fun createPlatformDgramModule(): KNodeDgramModule = BasePlatformDgramModule(Win32DgramBackend())
