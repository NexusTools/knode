package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions

internal interface ChildProcessBackendHandle {
    val pid: Int?
    fun writeStdin(data: ByteArray)
    fun closeStdin()
    fun readStdoutChunk(maxBytes: Int): ByteArray?
    fun readStderrChunk(maxBytes: Int): ByteArray?
    fun waitForExit(): Pair<Int?, String?>
    fun kill(signal: String): Boolean
    fun close()
}

internal interface ChildProcessPlatformBackend {
    val isWindows: Boolean
    fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle

    fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>>
}
