package com.nexustools.knode.mobile.android

import android.content.Context
import android.os.Debug
import com.nexustools.knode.jvm.KNodeJvmProcessBackend
import com.nexustools.knode.runtime.KNodeMemoryUsage
import java.io.File

/**
 * Android [com.nexustools.knode.runtime.KNodeProcessBackend] extending [KNodeJvmProcessBackend]
 * with Android [Context] sandbox directories and native heap telemetry via [Debug].
 */
class KNodeAndroidProcessBackend(
    private val contextProvider: () -> Context? = { KNodeAndroidRuntime.applicationContextOrNull() }
) : KNodeJvmProcessBackend(platform = "android") {
    private var explicitChdir: Boolean = false

    override fun cwd(): String {
        if (explicitChdir) {
            return super.cwd()
        }
        val appFiles = contextProvider()?.filesDir
        if (appFiles != null) {
            return appFiles.canonicalPath
        }
        return super.cwd()
    }

    override fun chdir(directory: String) {
        super.chdir(directory)
        explicitChdir = true
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val base = super.memoryUsage()
        val nativeAllocated = try {
            Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) {
                throw err
            }
            0L
        }
        return base.copy(
            external = nativeAllocated
        )
    }

    fun filesDir(): File? = contextProvider()?.filesDir

    fun cacheDir(): File? = contextProvider()?.cacheDir

    fun noBackupFilesDir(): File? = contextProvider()?.noBackupFilesDir

    fun externalFilesDir(type: String? = null): File? = contextProvider()?.getExternalFilesDir(type)

    fun packageName(): String = contextProvider()?.packageName.orEmpty()

    fun nativeLibraryDir(): String = contextProvider()?.applicationInfo?.nativeLibraryDir.orEmpty()
}
