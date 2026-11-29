package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule

internal actual fun createPlatformNetModule(): KNodeNetModule = BasePlatformNetModule(AndroidNetBackend())
