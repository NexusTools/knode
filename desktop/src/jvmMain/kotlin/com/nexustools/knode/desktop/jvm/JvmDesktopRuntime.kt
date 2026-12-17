package com.nexustools.knode.desktop.jvm

import com.nexustools.knode.jvm.KNodeJvmEventLoopHook
import com.nexustools.knode.jvm.KNodeJvmProcessBackend
import com.nexustools.knode.jvm.KNodeJvmRuntime
import com.nexustools.knode.loop.KNodeEventLoop
import java.io.File
import java.util.Locale

/**
 * Headless desktop JVM runtime bootstrapper and standard OS directory/executable path resolver.
 */
object JvmDesktopRuntime {
    val eventLoopHook: KNodeJvmEventLoopHook
        get() = KNodeJvmRuntime.eventLoopHook

    val processBackend: KNodeJvmProcessBackend
        get() = KNodeJvmRuntime.processBackend

    val isInstalled: Boolean
        get() = KNodeJvmRuntime.isInstalled

    fun install(
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        KNodeJvmRuntime.install(eventLoop = eventLoop, lazyDynamicLoading = lazyDynamicLoading)
    }

    fun createEventLoop(): KNodeEventLoop = KNodeJvmRuntime.createEventLoop()

    fun userHomeDirectory(): String =
        System.getProperty("user.home")?.takeIf { it.isNotBlank() }
            ?: System.getenv("HOME")?.takeIf { it.isNotBlank() }
            ?: System.getenv("USERPROFILE")?.takeIf { it.isNotBlank() }
            ?: "."

    fun tempDirectory(): String {
        val configured = System.getProperty("java.io.tmpdir")?.takeIf { it.isNotBlank() }
            ?: System.getenv("TMPDIR")?.takeIf { it.isNotBlank() }
            ?: System.getenv("TEMP")?.takeIf { it.isNotBlank() }
            ?: System.getenv("TMP")?.takeIf { it.isNotBlank() }
        if (configured != null) return configured
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        return if (os.startsWith("win") || os.contains("windows")) {
            val winDir = System.getenv("SystemRoot")?.takeIf { it.isNotBlank() }
                ?: System.getenv("WINDIR")?.takeIf { it.isNotBlank() }
                ?: "C:\\Windows"
            "$winDir\\Temp"
        } else {
            "/tmp"
        }
    }

    fun appDataDirectory(appName: String): String {
        val cleanName = appName.trim().ifEmpty { "knode" }
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        return when {
            os.contains("mac") || os.contains("darwin") -> {
                File(File(userHomeDirectory(), "Library/Application Support"), cleanName).absolutePath
            }
            os.startsWith("win") || os.contains("windows") -> {
                val base = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                    ?: File(userHomeDirectory(), "AppData\\Roaming").absolutePath
                File(base, cleanName).absolutePath
            }
            else -> {
                val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                    ?: File(userHomeDirectory(), ".local/share").absolutePath
                File(base, cleanName).absolutePath
            }
        }
    }

    fun configDirectory(appName: String): String {
        val cleanName = appName.trim().ifEmpty { "knode" }
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        return when {
            os.contains("mac") || os.contains("darwin") -> appDataDirectory(cleanName)
            os.startsWith("win") || os.contains("windows") -> appDataDirectory(cleanName)
            else -> {
                val base = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                    ?: File(userHomeDirectory(), ".config").absolutePath
                File(base, cleanName).absolutePath
            }
        }
    }

    fun cacheDirectory(appName: String): String {
        val cleanName = appName.trim().ifEmpty { "knode" }
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        return when {
            os.contains("mac") || os.contains("darwin") -> {
                File(File(userHomeDirectory(), "Library/Caches"), cleanName).absolutePath
            }
            os.startsWith("win") || os.contains("windows") -> {
                val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                    ?: File(userHomeDirectory(), "AppData\\Local").absolutePath
                File(File(base, cleanName), "Cache").absolutePath
            }
            else -> {
                val base = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                    ?: File(userHomeDirectory(), ".cache").absolutePath
                File(base, cleanName).absolutePath
            }
        }
    }
}
