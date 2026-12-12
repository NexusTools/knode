package com.nexustools.knode.aitooling

import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.os.KNodeOs
import java.io.File

internal actual fun hasWorkingFileSystemForTest(): Boolean {
    // AGP host unit tests with isReturnDefaultValues=true stub android.system.Os.stat/lstat to null.
    return try {
        KNodeFs.statSync(KNodeOs.tmpdir())
        true
    } catch (_: NullPointerException) {
        false
    }
}

internal actual fun cleanupTestTempDir(dir: String) {
    File(dir).deleteRecursively()
}
