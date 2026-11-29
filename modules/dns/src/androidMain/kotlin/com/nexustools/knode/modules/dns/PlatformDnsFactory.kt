package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule

internal actual fun createPlatformDnsModule(): KNodeDnsModule = BasePlatformDnsModule(AndroidDnsBackend())
