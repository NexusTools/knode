package com.nexustools.knode.codeanalysis

internal actual object CodeAnalysisTestBootstrap {
    actual fun ensureRuntimeInstalled() {
        // System backends resolve natively on JVM, Android, and Native targets.
    }

    actual fun hasWorkingFileSystem(): Boolean = true
}
