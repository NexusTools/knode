package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2Module

internal actual fun createPlatformHttp2Module(): KNodeHttp2Module = JsDelegatingHttp2Module()
