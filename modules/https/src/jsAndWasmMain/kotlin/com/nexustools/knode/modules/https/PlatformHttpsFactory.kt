package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpsModule

internal actual fun createPlatformHttpsModule(): KNodeHttpsModule = JsDelegatingHttpsModule()
