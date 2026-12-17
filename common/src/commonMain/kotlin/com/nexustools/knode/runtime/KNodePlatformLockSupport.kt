package com.nexustools.knode.runtime

@PublishedApi
internal expect fun createPlatformLockHandle(): Any?

@PublishedApi
internal expect fun lockPlatformHandle(handle: Any?)

@PublishedApi
internal expect fun unlockPlatformHandle(handle: Any?)
