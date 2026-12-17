package com.nexustools.knode.mobile.android

import android.content.Context
import android.os.Debug
import com.nexustools.knode.jvm.KNodeJvmProcessBackend
import com.nexustools.knode.runtime.KNodeMemoryUsage
import java.io.File
import kotlin.concurrent.Volatile

/**
 * Android [com.nexustools.knode.runtime.KNodeProcessBackend] extending [KNodeJvmProcessBackend]
 * with Android [Context] sandbox directories and native heap telemetry via [Debug].
 */
class KNodeAndroidProcessBackend(
    private val contextProvider: () -> Context? = { KNodeAndroidRuntime.applicationContextOrNull() }
) : KNodeJvmProcessBackend(platform = "android") {
    private class CachedFilesDir(
        val rawPath: String,
        val canonicalPath: String
    )

    @Volatile
    private var explicitChdir: Boolean = false

    @Volatile
    private var cachedFilesDir: CachedFilesDir? = null

    override fun cwd(): String {
        if (explicitChdir) {
            return super.cwd()
        }
        val appFiles = contextProvider()?.filesDir
        if (appFiles != null) {
            val rawPath = appFiles.path
            val cached = cachedFilesDir
            if (cached != null && cached.rawPath == rawPath) {
                return cached.canonicalPath
            }
            val canonical = appFiles.canonicalPath
            cachedFilesDir = CachedFilesDir(rawPath, canonical)
            return canonical
        }
        return super.cwd()
    }

    override fun chdir(directory: String) {
        super.chdir(directory)
        explicitChdir = true
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val base = super.memoryUsage()
        val nativeAllocated = if (isAndroidRuntime()) {
            Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)
        } else {
            0L
        }
        return base.copy(
            external = nativeAllocated
        )
    }

    private fun isAndroidRuntime(): Boolean {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val runtimeName = System.getProperty("java.runtime.name").orEmpty()
        return vmName.contains("Dalvik", ignoreCase = true) ||
            runtimeName.contains("Android", ignoreCase = true)
    }

    fun filesDir(): File? = contextProvider()?.filesDir

    fun cacheDir(): File? = contextProvider()?.cacheDir

    fun noBackupFilesDir(): File? = contextProvider()?.noBackupFilesDir

    fun externalFilesDir(type: String? = null): File? = contextProvider()?.getExternalFilesDir(type)

    fun packageName(): String = contextProvider()?.packageName.orEmpty()

    fun nativeLibraryDir(): String = contextProvider()?.applicationInfo?.nativeLibraryDir.orEmpty()
}
