package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcessModule

internal actual fun createPlatformChildProcessModule(): KNodeChildProcessModule =
    BasePlatformChildProcessModule(Win32ChildProcessBackend())
