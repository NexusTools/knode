package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsModule

internal actual fun createPlatformFsModule(): KNodeFsModule = BasePlatformFsModule(AndroidFsBackend())
