package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule

internal actual fun createPlatformClusterModule(): KNodeClusterModule = JsDelegatingClusterModule()
