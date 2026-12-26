package com.nexustools.knode.codeanalysis

internal expect object CodeAnalysisTestBootstrap {
    fun ensureRuntimeInstalled()
    fun hasWorkingFileSystem(): Boolean
}
