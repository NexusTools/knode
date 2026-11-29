package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule

internal actual fun createPlatformTtyModule(): KNodeTtyModule =
    BasePlatformTtyModule(AndroidTtyBackend())
