@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.linux

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.runtime.KNodeDynamicLibraryLoader
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodeNativeLibraryLoaderHook
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.ENOENT
import platform.posix.RTLD_GLOBAL
import platform.posix.RTLD_LOCAL
import platform.posix.RTLD_NOW
import platform.posix.SIGPIPE
import platform.posix.SIG_IGN
import platform.posix.dlclose
import platform.posix.dlerror
import platform.posix.dlopen
import platform.posix.dlsym
import platform.posix.getcwd
import platform.posix.readlink
import platform.posix.signal

/**
 * Linux POSIX `dlopen` / `dlsym` / `dlclose` dynamic library loader implementing
 * [KNodeNativeLibraryLoaderHook] for `libknode-mod-*.so` / `libknode-ext-*.so`.
 */
object PosixDynamicLibraryLoader : KNodeNativeLibraryLoaderHook {
    private val lock = KNodePlatformLock()
    private val loadedLibraries = LinkedHashMap<String, COpaquePointer>()
    private val invokedSymbols = HashSet<String>()
    private var sigPipeIgnored: Boolean = false

    fun registerHook() {
        ensureSigPipeIgnored()
        KNodeDynamicLibraryLoader.registerNativeLoader(this)
    }

    fun ensureSigPipeIgnored() {
        lock.withLock {
            if (!sigPipeIgnored) {
                signal(SIGPIPE, SIG_IGN)
                sigPipeIgnored = true
            }
        }
    }

    @OptIn(KNodeInternalNativeSpi::class)
    override fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean {
        val cleanStem = sharedLibStem.trim()
        val cleanSymbol = symbolName.trim()
        if (cleanStem.isEmpty() || cleanSymbol.isEmpty()) return false

        val key = "$cleanStem::$cleanSymbol"
        if (lock.withLock { invokedSymbols.contains(key) }) {
            return true
        }

        val handle = openLibraryOrNull(cleanStem, global = true) ?: return false
        val sym = findSymbol(handle, cleanSymbol) ?: return false
        val alreadyInvoked = lock.withLock {
            if (invokedSymbols.contains(key)) {
                true
            } else {
                invokedSymbols.add(key)
                false
            }
        }
        if (!alreadyInvoked) {
            sym.reinterpret<CFunction<() -> Unit>>().invoke()
        }
        return true
    }

    override fun isLibraryLoaded(sharedLibStem: String): Boolean =
        lock.withLock { loadedLibraries.containsKey(sharedLibStem.trim()) }

    @KNodeInternalNativeSpi
    fun openLibrary(sharedLibStemOrPath: String, global: Boolean = false): COpaquePointer {
        return openLibraryOrNull(sharedLibStemOrPath, global) ?: run {
            val err = dlerror()?.toKString() ?: "dlopen failed"
            throw KNodeSystemException(
                code = "ENOENT",
                errno = -ENOENT,
                syscall = "dlopen",
                path = sharedLibStemOrPath,
                message = "dlopen('$sharedLibStemOrPath') failed: $err"
            )
        }
    }

    @KNodeInternalNativeSpi
    fun openLibraryOrNull(sharedLibStemOrPath: String, global: Boolean = false): COpaquePointer? {
        val key = sharedLibStemOrPath.trim()
        if (key.isEmpty()) return null
        lock.withLock { loadedLibraries[key] }?.let { return it }

        val flags = RTLD_NOW or if (global) RTLD_GLOBAL else RTLD_LOCAL
        for (candidate in candidateLibraryNames(key)) {
            dlerror()
            val handle = dlopen(candidate, flags)
            if (handle != null) {
                lock.withLock { loadedLibraries[key] = handle }
                return handle
            }
        }
        return null
    }

    @KNodeInternalNativeSpi
    fun findSymbol(handle: COpaquePointer, symbolName: String): COpaquePointer? {
        dlerror()
        return dlsym(handle, symbolName)
    }

    fun closeLibrary(sharedLibStemOrPath: String): Boolean {
        val key = sharedLibStemOrPath.trim()
        val handle = lock.withLock { loadedLibraries.remove(key) } ?: return false
        return dlclose(handle) == 0
    }

    private fun candidateLibraryNames(stemOrPath: String): List<String> {
        if (stemOrPath.contains('/') || stemOrPath.endsWith(".so") || stemOrPath.contains(".so.")) {
            return listOf(stemOrPath)
        }
        val soName = if (stemOrPath.startsWith("lib")) "$stemOrPath.so" else "lib$stemOrPath.so"
        val out = LinkedHashSet<String>()
        out.add(soName)
        readExeDir()?.let { dir ->
            out.add("$dir/$soName")
            out.add("$dir/lib/$soName")
        }
        readCwd()?.let { cwd ->
            out.add("${cwd.trimEnd('/')}/$soName")
        }
        return out.toList()
    }

    private fun readExeDir(): String? {
        val buf = ByteArray(4096)
        val n = buf.usePinned { pinned ->
            readlink("/proc/self/exe", pinned.addressOf(0), (buf.size - 1).convert()).toInt()
        }
        if (n <= 0) return null
        val exePath = buf.decodeToString(0, n)
        val slash = exePath.lastIndexOf('/')
        return if (slash > 0) exePath.substring(0, slash) else null
    }

    private fun readCwd(): String? {
        val buf = ByteArray(4096)
        val ptr = buf.usePinned { pinned ->
            getcwd(pinned.addressOf(0), buf.size.convert())
        } ?: return null
        return ptr.toKString()
    }
}
