package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule

internal actual fun createPlatformCryptoModule(): KNodeCryptoModule = JsDelegatingCryptoModule()
