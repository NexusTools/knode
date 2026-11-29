package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeWorkerThreadsModule

internal actual fun createPlatformWorkerThreadsModule(): KNodeWorkerThreadsModule =
    BasePlatformWorkerThreadsModule()
