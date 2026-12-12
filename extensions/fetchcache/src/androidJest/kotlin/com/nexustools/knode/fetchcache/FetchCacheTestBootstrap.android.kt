package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.modules.fetch.KNodeFetch
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.os.KNodeOs

internal actual object FetchCacheTestBootstrap {
    actual fun ensureRuntimeInstalled() {
        // Android Robolectric host runtime resolves JVM/Android backends lazily.
    }

    actual fun hasWorkingFileSystem(): Boolean {
        // AGP host unit tests with isReturnDefaultValues=true stub android.system.Os.stat/lstat to null.
        return try {
            KNodeFs.statSync(KNodeOs.tmpdir())
            true
        } catch (_: NullPointerException) {
            false
        }
    }

    actual fun upstreamFetch(): KNodeFetchModule = KNodeFetch
}
