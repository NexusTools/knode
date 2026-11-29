package com.nexustools.knode.mobile.ios

import com.nexustools.knode.apple.AppleEventLoopHook
import com.nexustools.knode.apple.AppleProcessBackend
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSLibraryDirectory
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * iOS implementation of [com.nexustools.knode.runtime.KNodeProcessBackend] extending
 * [AppleProcessBackend] with iOS App Sandbox container directory resolution.
 */
class KNodeIosProcessBackend(
    eventLoopHook: AppleEventLoopHook = AppleEventLoopHook()
) : AppleProcessBackend(eventLoopHook = eventLoopHook) {
    override val platform: String = "ios"

    fun homeDirectory(): String = NSHomeDirectory()

    fun temporaryDirectory(): String = NSTemporaryDirectory().trimEnd('/')

    fun documentsDirectory(): String = resolveSandboxDirectory(NSDocumentDirectory, "Documents")

    fun cachesDirectory(): String = resolveSandboxDirectory(NSCachesDirectory, "Library/Caches")

    fun libraryDirectory(): String = resolveSandboxDirectory(NSLibraryDirectory, "Library")

    fun applicationSupportDirectory(): String =
        resolveSandboxDirectory(NSApplicationSupportDirectory, "Library/Application Support")

    private fun resolveSandboxDirectory(directory: NSSearchPathDirectory, fallbackRelative: String): String {
        val urls = NSFileManager.defaultManager.URLsForDirectory(directory, inDomains = NSUserDomainMask)
        val first = urls.firstOrNull() as? NSURL
        val resolved = first?.path?.trimEnd('/')
        if (!resolved.isNullOrEmpty()) return resolved
        return "${homeDirectory().trimEnd('/')}/$fallbackRelative"
    }
}
