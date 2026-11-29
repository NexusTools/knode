package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpModule

internal actual fun createPlatformHttpModule(): KNodeHttpModule = JsDelegatingHttpModule()
