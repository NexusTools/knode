package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule

internal actual fun createPlatformOsModule(): KNodeOsModule = JsDelegatingOsModule()
