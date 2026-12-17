package com.nexustools.knode.modules.tty

import com.nexustools.knode.io.KNodeDisposable

internal expect object PlatformTty {
    fun isatty(fd: Int): Boolean
    fun getWindowSize(fd: Int): Pair<Int, Int>
    fun setRawMode(fd: Int, mode: Boolean)
    fun writeToFd(fd: Int, data: ByteArray)
    fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable?
    fun startWatchResize(fd: Int, onResize: () -> Unit): KNodeDisposable?
}
