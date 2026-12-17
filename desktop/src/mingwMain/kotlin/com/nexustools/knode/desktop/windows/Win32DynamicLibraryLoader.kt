@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.runtime.KNodeDynamicLibraryLoader
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodeNativeLibraryLoaderHook
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import platform.windows.FreeLibrary
import platform.windows.GetCurrentDirectoryW
import platform.windows.GetModuleFileNameW
import platform.windows.GetModuleHandleW
import platform.windows.GetProcAddress
import platform.windows.HMODULE
import platform.windows.LoadLibraryW

/**
 * Win32 `LoadLibraryW` / `GetProcAddress` / `GetModuleHandleW` / `FreeLibrary` dynamic
 * library loader implementing [KNodeNativeLibraryLoaderHook] for `knode-mod-*.dll` / `knode-ext-*.dll`.
 */
object Win32DynamicLibraryLoader : KNodeNativeLibraryLoaderHook {
    private val lock = KNodePlatformLock()
    private val loadedModules = LinkedHashMap<String, HMODULE>()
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

        val module = openLibraryOrNull(cleanStem) ?: return false
        val proc = getProcAddress(module, cleanSymbol) ?: return false
        val alreadyInvoked = lock.withLock {
            if (invokedSymbols.contains(invocationKey)) {
                true
            } else {
                invokedSymbols.add(invocationKey)
                false
            }
        }
        if (!alreadyInvoked) {
            proc.reinterpret<CFunction<() -> Unit>>().invoke()
        }
        return true
    }

    override fun isLibraryLoaded(sharedLibStem: String): Boolean =
        lock.withLock { loadedModules.containsKey(sharedLibStem.trim()) }

    @KNodeInternalNativeSpi
    fun openLibrary(stemOrPath: String): HMODULE {
        return openLibraryOrNull(stemOrPath)
            ?: throw Win32ErrorTranslator.toSystemException("LoadLibraryW", path = stemOrPath)
    }

    @KNodeInternalNativeSpi
    fun openLibraryOrNull(stemOrPath: String): HMODULE? {
        val key = stemOrPath.trim()
        if (key.isEmpty()) return null
        lock.withLock { loadedModules[key] }?.let { return it }

        for (candidate in candidateDllNames(key)) {
            val handle = GetModuleHandleW(candidate) ?: LoadLibraryW(candidate)
            if (handle != null) {
                lock.withLock { loadedModules[key] = handle }
                return handle
            }
        }
        return null
    }

    @KNodeInternalNativeSpi
    fun getProcAddress(module: HMODULE, symbolName: String): COpaquePointer? =
        GetProcAddress(module, symbolName)

    @KNodeInternalNativeSpi
    fun getModuleHandle(moduleName: String?): HMODULE? =
        GetModuleHandleW(moduleName)

    fun freeLibrary(stemOrPath: String): Boolean {
        val key = stemOrPath.trim()
        val handle = lock.withLock { loadedModules.remove(key) } ?: return false
        return FreeLibrary(handle) != 0
    }

    private fun candidateDllNames(stemOrPath: String): List<String> {
        if (stemOrPath.contains('\\') || stemOrPath.contains('/') || stemOrPath.endsWith(".dll", ignoreCase = true)) {
            return listOf(stemOrPath)
        }
        val dllName = "$stemOrPath.dll"
        val out = LinkedHashSet<String>()
        readExeDir()?.let { exeDir ->
            out.add("$exeDir\\$dllName")
        }
        readCwd()?.let { cwd ->
            out.add("${cwd.trimEnd('\\', '/')}\\$dllName")
        }
        out.add(dllName)
        return out.toList()
    }

    private fun readExeDir(): String? = memScoped {
        val buf = allocArray<UShortVar>(1024)
        val len = GetModuleFileNameW(null, buf, 1024u)
        if (len == 0u) return@memScoped null
        val path = buf.toKString()
        val sep = maxOf(path.lastIndexOf('\\'), path.lastIndexOf('/'))
        if (sep > 0) path.substring(0, sep) else null
    }

    private fun readCwd(): String? = memScoped {
        val needed = GetCurrentDirectoryW(0u, null)
        if (needed == 0u) return@memScoped null
        val buf = allocArray<UShortVar>(needed.toInt())
        val actual = GetCurrentDirectoryW(needed, buf)
        if (actual == 0u) null else buf.toKString()
    }
}
