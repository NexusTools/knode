package com.nexustools.knode.loop

internal expect class KNodePlatformWaitSignal() {
    fun signal()
    fun awaitMillis(timeoutMs: Long)
}

internal expect object KNodeLoopPlatformSupport {
    fun currentLoop(): KNodeEventLoop?
    fun setCurrentLoop(loop: KNodeEventLoop?)
    fun internalFrameDepth(): Int
    fun setInternalFrameDepth(depth: Int)
    fun createDefaultHook(): KNodeEventLoopHook
}
