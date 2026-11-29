package com.nexustools.knode.jvm

internal expect object KNodeJvmPlatformRuntime {
    fun currentPid(): Int
    fun currentPpid(): Int
    fun currentCommandArgs(): List<String>
    fun currentExecPath(): String
    fun currentExecArgv(): List<String>
    fun killProcess(pid: Int, signal: String): Boolean
    fun normalizedOsPlatform(): String
    fun normalizedCpuArch(): String
}
