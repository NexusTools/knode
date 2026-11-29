package com.nexustools.knode.idea.model

/**
 * Starter project templates offered by the standalone KNode New Project Wizard.
 */
enum class KNodeProjectTemplateType(
    val id: String,
    val displayName: String,
    val description: String,
    val defaultTargets: Set<KNodeTargetBackend>,
    val defaultModules: Set<String>,
    val defaultExtensions: Set<KNodeExtensionModule>,
    val defaultLazyLoadModules: Boolean = false
) {
    NODEJS_CLI(
        id = "nodejs-cli",
        displayName = "CLI & System Utility",
        description = "Cross-platform native desktop + JVM CLI tool using fs, path, os, and process.",
        defaultTargets = linkedSetOf(
            KNodeTargetBackend.JVM,
            KNodeTargetBackend.WINDOWS,
            KNodeTargetBackend.MACOS,
            KNodeTargetBackend.LINUX
        ),
        defaultModules = linkedSetOf("fs", "path", "os", "process", "console"),
        defaultExtensions = emptySet()
    ),
    MULTIPLATFORM_SERVER(
        id = "multiplatform-server",
        displayName = "HTTP & Realtime Server",
        description = "Multiplatform backend service with HTTP/HTTPS server, crypto, streams, and WebSockets.",
        defaultTargets = KNodeTargetBackend.serverDefaults(),
        defaultModules = linkedSetOf("http", "https", "fs", "path", "crypto", "stream", "zlib"),
        defaultExtensions = linkedSetOf(KNodeExtensionModule.WEBSOCKETS_SERVER)
    ),
    FULLSTACK_WEB_NODE(
        id = "fullstack-web-node",
        displayName = "Full-Stack Web + Node.js App",
        description = "Dual browser (Web) and Node.js JS/Wasm targets sharing KNode APIs cleanly.",
        defaultTargets = linkedSetOf(
            KNodeTargetBackend.JVM,
            KNodeTargetBackend.WEB,
            KNodeTargetBackend.NODEJS
        ),
        defaultModules = linkedSetOf("fetch", "url", "crypto", "events", "buffer"),
        defaultExtensions = linkedSetOf(KNodeExtensionModule.WEBSOCKETS, KNodeExtensionModule.HTMLPARSER)
    ),
    MOBILE_BRIDGE(
        id = "mobile-bridge",
        displayName = "Mobile & Desktop KNode App",
        description = "Shared Node.js-compatible runtime layer targeting Android, iOS, iPadOS, and Desktop.",
        defaultTargets = linkedSetOf(
            KNodeTargetBackend.ANDROID,
            KNodeTargetBackend.IOS,
            KNodeTargetBackend.IPADOS,
            KNodeTargetBackend.JVM
        ),
        defaultModules = linkedSetOf("fs", "path", "crypto", "fetch", "url"),
        defaultExtensions = linkedSetOf(KNodeExtensionModule.BINARY_CODECS)
    ),
    LIBRARY(
        id = "library",
        displayName = "KNode Reusable Library",
        description = "Multiplatform KNode library targeting all supported server, mobile, and web platforms.",
        defaultTargets = KNodeTargetBackend.allTargets(),
        defaultModules = linkedSetOf("stream", "buffer", "events"),
        defaultExtensions = emptySet()
    );

    companion object {
        fun findById(id: String): KNodeProjectTemplateType? =
            values().firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }
}
