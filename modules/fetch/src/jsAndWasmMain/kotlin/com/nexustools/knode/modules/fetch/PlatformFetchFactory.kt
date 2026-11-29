package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchModule

internal actual fun createPlatformFetchModule(): KNodeFetchModule = JsDelegatingFetchModule()
