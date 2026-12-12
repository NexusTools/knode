package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.fs.KNodeFs

internal actual fun hasWorkingFileSystemForTest(): Boolean = !PlatformAiTooling.isBrowserEnvironment()

internal actual fun cleanupTestTempDir(dir: String) {
    KNodeFs.rmSync(dir, KNodeFsRmOptions(recursive = true, force = true))
}
