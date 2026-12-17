package com.nexustools.knode.modules.childprocess

internal interface ChildProcessBackendHandle {
    val pid: Int?
    val ipcTransport: ChildProcessIpcTransport?
        get() = null
    fun writeStdin(data: ByteArray)
    fun closeStdin()
    fun readStdoutChunk(maxBytes: Int): ByteArray?
    fun readStderrChunk(maxBytes: Int): ByteArray?
    fun waitForExit(): Pair<Int?, String?>
    fun kill(signal: String): Boolean
    fun close()
}
