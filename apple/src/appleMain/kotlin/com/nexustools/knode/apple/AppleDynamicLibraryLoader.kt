@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.runtime.KNodeDynamicLibraryLoader
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodeNativeLibraryLoaderHook
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.posix.RTLD_GLOBAL
import platform.posix.RTLD_LOCAL
import platform.posix.RTLD_NOW
import platform.posix.dlclose
import platform.posix.dlerror
import platform.posix.dlopen
import platform.posix.dlsym

/**
 * Darwin `dlopen` / `dlsym` / `dlclose` dynamic library loader implementing [KNodeNativeLibraryLoaderHook]
 * for shared Apple native modules (`libknode-mod-*.dylib` / `libknode-ext-*.dylib`).
 */
object AppleDynamicLibraryLoader : KNodeNativeLibraryLoaderHook {
    private val lock = KNodePlatformLock()
    private val loadedLibraries = LinkedHashMap<String, COpaquePointer>()
    private val invokedSymbols = HashSet<String>()

    fun registerHook() {
        KNodeDynamicLibraryLoader.registerNativeLoader(this)
    }

    @OptIn(KNodeInternalNativeSpi::class)
    override fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean {
        val cleanStem = sharedLibStem.trim()
        val cleanSymbol = symbolName.trim()
        if (cleanStem.isEmpty() || cleanSymbol.isEmpty()) return false

        val invocationKey = "$cleanStem::$cleanSymbol"
        if (lock.withLock { invokedSymbols.contains(invocationKey) }) {
            return true
        }

        val handle = openLibraryOrNull(cleanStem, global = true) ?: return false
        val sym = findSymbol(handle, cleanSymbol) ?: return false
        val alreadyInvoked = lock.withLock {
            if (invokedSymbols.contains(invocationKey)) {
                true
            } else {
                invokedSymbols.add(invocationKey)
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
                errno = -2,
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
        val handle = lock.withLock {
            loadedLibraries.remove(key)
        } ?: return false
        return dlclose(handle) == 0
    }

    private fun candidateLibraryNames(stemOrPath: String): List<String> {
        if (stemOrPath.contains('/') || stemOrPath.endsWith(".dylib")) {
            return listOf(stemOrPath)
        }
        val dylibName = if (stemOrPath.startsWith("lib")) "$stemOrPath.dylib" else "lib$stemOrPath.dylib"
        val out = LinkedHashSet<String>()
        out.add(dylibName)
        out.add("@rpath/$dylibName")
        out.add("@executable_path/$dylibName")
        out.add("@loader_path/$dylibName")

        val cwd = NSFileManager.defaultManager.currentDirectoryPath
        if (cwd.isNotEmpty()) {
            out.add("${cwd.trimEnd('/')}/$dylibName")
        }
        val bundle = NSBundle.mainBundle
        bundle.privateFrameworksPath?.takeIf { it.isNotEmpty() }?.let { fwDir ->
            out.add("${fwDir.trimEnd('/')}/$dylibName")
        }
        bundle.executablePath?.substringBeforeLast('/')?.takeIf { it.isNotEmpty() }?.let { exeDir ->
            out.add("$exeDir/$dylibName")
        }
        return out.toList()
    }
}
