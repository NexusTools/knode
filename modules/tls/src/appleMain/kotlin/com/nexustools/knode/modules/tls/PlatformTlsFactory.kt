package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeTlsModule

internal actual fun createPlatformTlsModule(): KNodeTlsModule =
    BasePlatformTlsModule(AppleTlsBackend())
