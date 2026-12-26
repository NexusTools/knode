package com.nexustools.knode.gradle

/**
 * Single authoritative registry of first-party `:extensions:*` modules shared across
 * [KNodeExtensionsConfig], [com.nexustools.knode.gradle.spi.KNodeBuiltinExtensionsContributor],
 * and [KNodeNativeSharedLibraryCatalog].
 */
internal object KNodeBuiltinExtensionCatalog {
    data class Descriptor(
        val modulePath: String,
        val uniqueName: String,
        val sharedLibStem: String,
        val excludedOnWeb: Boolean = false,
        val contributorTrigger: Boolean = true,
        val requirementLabel: String? = null,
        val requiredBuiltinModules: List<String> = emptyList(),
        val additionalExtensionDependencies: List<String> = emptyList(),
        val aliases: List<String> = emptyList()
    )

    private val WEBSOCKETS_BUILTIN_MODULES = listOf("net", "tls", "http", "https", "crypto", "zlib", "stream")
    private val SOCKETIO_BUILTIN_MODULES = listOf("http", "https", "url")
    private val FTP_BUILTIN_MODULES = listOf("net", "tls", "fs")
    private val MAIL_BUILTIN_MODULES = listOf("net", "tls", "crypto", "fs")

    val DESCRIPTORS: List<Descriptor> = listOf(
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_BINARY_CODECS,
            uniqueName = "com.nexustools.knode.extensions:binarycodecs",
            sharedLibStem = "knode-ext-binarycodecs",
            aliases = listOf("binarycodecs", "binary-codecs")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_IPC,
            uniqueName = "com.nexustools.knode.extensions:ipc",
            sharedLibStem = "knode-ext-ipc",
            excludedOnWeb = true,
            aliases = listOf("ipc")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_HTMLPARSER,
            uniqueName = "com.nexustools.knode.extensions:htmlparser",
            sharedLibStem = "knode-ext-htmlparser",
            aliases = listOf("htmlparser")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_WEBSOCKETS_COMMON,
            uniqueName = "com.nexustools.knode.extensions.websockets:common",
            sharedLibStem = "knode-ext-websockets-common",
            contributorTrigger = false,
            requirementLabel = "extension:websockets",
            requiredBuiltinModules = WEBSOCKETS_BUILTIN_MODULES,
            aliases = listOf("websockets:common")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT,
            uniqueName = "com.nexustools.knode.extensions.websockets:client",
            sharedLibStem = "knode-ext-websockets-client",
            requirementLabel = "extension:websockets",
            requiredBuiltinModules = WEBSOCKETS_BUILTIN_MODULES,
            aliases = listOf("websockets", "websockets:client", "websockets-client")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER,
            uniqueName = "com.nexustools.knode.extensions.websockets:server",
            sharedLibStem = "knode-ext-websockets-server",
            excludedOnWeb = true,
            requirementLabel = "extension:websockets",
            requiredBuiltinModules = WEBSOCKETS_BUILTIN_MODULES,
            aliases = listOf("websockets:server")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_SOCKETIO_COMMON,
            uniqueName = "com.nexustools.knode.extensions.socket.io:common",
            sharedLibStem = "knode-ext-socket-io-common",
            contributorTrigger = false,
            aliases = listOf("socket.io:common")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_SOCKETIO_CLIENT,
            uniqueName = "com.nexustools.knode.extensions.socket.io:client",
            sharedLibStem = "knode-ext-socket-io-client",
            requirementLabel = "extension:socket.io",
            requiredBuiltinModules = SOCKETIO_BUILTIN_MODULES,
            additionalExtensionDependencies = listOf(KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT),
            aliases = listOf("socket.io", "socketio", "socket.io:client")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER,
            uniqueName = "com.nexustools.knode.extensions.socket.io:server",
            sharedLibStem = "knode-ext-socket-io-server",
            excludedOnWeb = true,
            requirementLabel = "extension:socket.io",
            requiredBuiltinModules = SOCKETIO_BUILTIN_MODULES,
            additionalExtensionDependencies = listOf(KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER),
            aliases = listOf("socket.io:server")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_FTP_COMMON,
            uniqueName = "com.nexustools.knode.extensions.ftp:common",
            sharedLibStem = "knode-ext-ftp-common",
            contributorTrigger = false,
            aliases = listOf("ftp:common")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_FTP_CLIENT,
            uniqueName = "com.nexustools.knode.extensions.ftp:client",
            sharedLibStem = "knode-ext-ftp-client",
            excludedOnWeb = true,
            requirementLabel = "extension:ftp",
            requiredBuiltinModules = FTP_BUILTIN_MODULES,
            aliases = listOf("ftp", "ftp:client")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_FTP_SERVER,
            uniqueName = "com.nexustools.knode.extensions.ftp:server",
            sharedLibStem = "knode-ext-ftp-server",
            excludedOnWeb = true,
            requirementLabel = "extension:ftp",
            requiredBuiltinModules = FTP_BUILTIN_MODULES,
            aliases = listOf("ftp:server")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_MAIL_COMMON,
            uniqueName = "com.nexustools.knode.extensions.mail:common",
            sharedLibStem = "knode-ext-mail-common",
            contributorTrigger = false,
            aliases = listOf("mail", "mail:common")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_MAIL_SMTP,
            uniqueName = "com.nexustools.knode.extensions.mail:smtp",
            sharedLibStem = "knode-ext-mail-smtp",
            excludedOnWeb = true,
            requirementLabel = "extension:mail",
            requiredBuiltinModules = MAIL_BUILTIN_MODULES,
            aliases = listOf("mail:smtp", "smtp")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_MAIL_IMAP,
            uniqueName = "com.nexustools.knode.extensions.mail:imap",
            sharedLibStem = "knode-ext-mail-imap",
            excludedOnWeb = true,
            requirementLabel = "extension:mail",
            requiredBuiltinModules = MAIL_BUILTIN_MODULES,
            aliases = listOf("mail:imap", "imap")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_MAIL_POP3,
            uniqueName = "com.nexustools.knode.extensions.mail:pop3",
            sharedLibStem = "knode-ext-mail-pop3",
            excludedOnWeb = true,
            requirementLabel = "extension:mail",
            requiredBuiltinModules = MAIL_BUILTIN_MODULES,
            aliases = listOf("mail:pop3", "pop3")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_MYSQL,
            uniqueName = "com.nexustools.knode.extensions:mysql",
            sharedLibStem = "knode-ext-mysql",
            excludedOnWeb = true,
            requirementLabel = "extension:mysql",
            requiredBuiltinModules = listOf("net", "tls", "crypto", "zlib"),
            aliases = listOf("mysql")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_WEBRTC,
            uniqueName = "com.nexustools.knode.extensions:webrtc",
            sharedLibStem = "knode-ext-webrtc",
            requirementLabel = "extension:webrtc",
            requiredBuiltinModules = listOf("dgram", "tls", "crypto"),
            aliases = listOf("webrtc")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_GAMEPAD,
            uniqueName = "com.nexustools.knode.extensions:gamepad",
            sharedLibStem = "knode-ext-gamepad",
            aliases = listOf("gamepad")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_NULLLOGGER,
            uniqueName = "com.nexustools.knode.extensions:nulllogger",
            sharedLibStem = "knode-ext-nulllogger",
            requirementLabel = "extension:nulllogger",
            requiredBuiltinModules = listOf("tty", "util"),
            aliases = listOf("nulllogger")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_FETCHCACHE,
            uniqueName = "com.nexustools.knode.extensions:fetchcache",
            sharedLibStem = "knode-ext-fetchcache",
            requirementLabel = "extension:fetchcache",
            requiredBuiltinModules = listOf("fetch", "fs", "path", "crypto", "url", "stream"),
            additionalExtensionDependencies = listOf(KNodeExtensionsConfig.MODULE_NULLLOGGER),
            aliases = listOf("fetchcache")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_COMMON,
            uniqueName = "com.nexustools.knode.extensions.aitooling:common",
            sharedLibStem = "knode-ext-aitooling-common",
            requirementLabel = "extension:aitooling:common",
            requiredBuiltinModules = listOf("http", "https", "fetch", "url", "fs", "path", "os", "crypto"),
            additionalExtensionDependencies = listOf(
                KNodeExtensionsConfig.MODULE_NULLLOGGER,
                KNodeExtensionsConfig.MODULE_BINARY_CODECS,
                KNodeExtensionsConfig.MODULE_SCHEMA
            ),
            aliases = listOf("aitooling", "aitooling:common", "aitooling-common")
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_OPENAI,
            provider = "openai"
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_CLAUDE,
            provider = "claude"
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_GEMINI,
            provider = "gemini"
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_GROK,
            provider = "grok"
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_LMSTUDIO,
            provider = "lmstudio"
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_ANTIGRAVITY,
            provider = "antigravity",
            extraBuiltinModules = listOf("child-process")
        ),
        aitoolingProviderDescriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AITOOLING_COPILOT,
            provider = "copilot"
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_DAEMON,
            uniqueName = "com.nexustools.knode.extensions:daemon",
            sharedLibStem = "knode-ext-daemon",
            requirementLabel = "extension:daemon",
            requiredBuiltinModules = listOf("fs", "path", "os"),
            additionalExtensionDependencies = listOf(
                KNodeExtensionsConfig.MODULE_NULLLOGGER,
                KNodeExtensionsConfig.MODULE_BINARY_CODECS,
                KNodeExtensionsConfig.MODULE_IPC
            ),
            aliases = listOf("daemon")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_LOCATION,
            uniqueName = "com.nexustools.knode.extensions:location",
            sharedLibStem = "knode-ext-location",
            aliases = listOf("location", "geolocation")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_USB,
            uniqueName = "com.nexustools.knode.extensions:usb",
            sharedLibStem = "knode-ext-usb",
            aliases = listOf("usb", "webusb")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_BLUETOOTH,
            uniqueName = "com.nexustools.knode.extensions:bluetooth",
            sharedLibStem = "knode-ext-bluetooth",
            aliases = listOf("bluetooth", "ble")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_WIFI,
            uniqueName = "com.nexustools.knode.extensions:wifi",
            sharedLibStem = "knode-ext-wifi",
            aliases = listOf("wifi", "wlan")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_SERIAL,
            uniqueName = "com.nexustools.knode.extensions:serial",
            sharedLibStem = "knode-ext-serial",
            aliases = listOf("serial", "webserial")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_WEBAUTHN,
            uniqueName = "com.nexustools.knode.extensions:webauthn",
            sharedLibStem = "knode-ext-webauthn",
            requirementLabel = "extension:webauthn",
            requiredBuiltinModules = listOf("crypto"),
            aliases = listOf("webauthn", "passkey", "fido2")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_SCHEMA,
            uniqueName = "com.nexustools.knode.extensions:schema",
            sharedLibStem = "knode-ext-schema",
            additionalExtensionDependencies = listOf(KNodeExtensionsConfig.MODULE_BINARY_CODECS),
            aliases = listOf("schema")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_OPC,
            uniqueName = "com.nexustools.knode.extensions:opc",
            sharedLibStem = "knode-ext-opc",
            excludedOnWeb = false,
            requiredBuiltinModules = listOf("zlib", "fs", "path", "stream"),
            additionalExtensionDependencies = listOf(
                KNodeExtensionsConfig.MODULE_HTMLPARSER,
                KNodeExtensionsConfig.MODULE_BINARY_CODECS,
                KNodeExtensionsConfig.MODULE_NULLLOGGER
            ),
            aliases = listOf("opc")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_AST_COMMON,
            uniqueName = "com.nexustools.knode.extensions.ast:common",
            sharedLibStem = "knode-ext-ast-common",
            excludedOnWeb = false,
            contributorTrigger = false,
            aliases = listOf("ast", "ast:common", "ast-common")
        ),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_KOTLIN, "kotlin"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_JAVA, "java"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_JAVASCRIPT, "javascript"),
        astLanguageDescriptor(
            KNodeExtensionsConfig.MODULE_AST_TYPESCRIPT,
            "typescript",
            extraDeps = listOf(KNodeExtensionsConfig.MODULE_AST_JAVASCRIPT)
        ),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_PHP, "php"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_SWIFT, "swift"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_PYTHON, "python"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_C, "c"),
        astLanguageDescriptor(
            KNodeExtensionsConfig.MODULE_AST_CPP,
            "cpp",
            extraDeps = listOf(KNodeExtensionsConfig.MODULE_AST_C)
        ),
        astLanguageDescriptor(
            KNodeExtensionsConfig.MODULE_AST_OBJC,
            "objc",
            extraDeps = listOf(KNodeExtensionsConfig.MODULE_AST_C, KNodeExtensionsConfig.MODULE_AST_CPP)
        ),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_CSHARP, "csharp"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_RUST, "rust"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_GO, "go"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_DART, "dart"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_RUBY, "ruby"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_SQL, "sql"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_HTML, "html"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_CSS, "css"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_JSON, "json"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_YAML, "yaml"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_TOML, "toml"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_MARKDOWN, "markdown"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_SHELL, "shell"),
        astLanguageDescriptor(KNodeExtensionsConfig.MODULE_AST_GLSL, "glsl"),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_CODEANALYSIS,
            uniqueName = "com.nexustools.knode.extensions:codeanalysis",
            sharedLibStem = "knode-ext-codeanalysis",
            excludedOnWeb = false,
            requiredBuiltinModules = listOf("fs", "path", "crypto"),
            additionalExtensionDependencies = listOf(
                KNodeExtensionsConfig.MODULE_AST_COMMON,
                KNodeExtensionsConfig.MODULE_NULLLOGGER,
                KNodeExtensionsConfig.MODULE_BINARY_CODECS
            ),
            aliases = listOf("codeanalysis", "code-analysis")
        ),
        Descriptor(
            modulePath = KNodeExtensionsConfig.MODULE_EXPRESS,
            uniqueName = "com.nexustools.knode.extensions:express",
            sharedLibStem = "knode-ext-express",
            excludedOnWeb = true,
            requirementLabel = "extension:express",
            requiredBuiltinModules = listOf("http", "https", "net", "tls", "fs", "path", "url", "querystring", "crypto", "zlib", "stream"),
            additionalExtensionDependencies = listOf(KNodeExtensionsConfig.MODULE_NULLLOGGER),
            aliases = listOf("express")
        )
    )

    private fun aitoolingProviderDescriptor(
        modulePath: String,
        provider: String,
        extraBuiltinModules: List<String> = emptyList()
    ): Descriptor = Descriptor(
        modulePath = modulePath,
        uniqueName = "com.nexustools.knode.extensions.aitooling:$provider",
        sharedLibStem = "knode-ext-aitooling-$provider",
        excludedOnWeb = false,
        requirementLabel = "extension:aitooling:$provider",
        requiredBuiltinModules = listOf("http", "https", "fetch", "url") + extraBuiltinModules,
        additionalExtensionDependencies = listOf(
            KNodeExtensionsConfig.MODULE_AITOOLING_COMMON,
            KNodeExtensionsConfig.MODULE_NULLLOGGER
        ),
        aliases = listOf("aitooling:$provider", "aitooling-$provider", provider)
    )

    private fun astLanguageDescriptor(
        modulePath: String,
        lang: String,
        extraDeps: List<String> = emptyList()
    ): Descriptor = Descriptor(
        modulePath = modulePath,
        uniqueName = "com.nexustools.knode.extensions.ast:$lang",
        sharedLibStem = "knode-ext-ast-$lang",
        excludedOnWeb = false,
        additionalExtensionDependencies = listOf(KNodeExtensionsConfig.MODULE_AST_COMMON) + extraDeps,
        aliases = listOf("ast:$lang", "ast-$lang")
    )

    val TRIGGER_MODULE_PATHS: Set<String> =
        DESCRIPTORS.filter { it.contributorTrigger }.mapTo(linkedSetOf()) { it.modulePath }

    val WEB_EXCLUDED_MODULE_PATHS: Set<String> =
        DESCRIPTORS.filter { it.excludedOnWeb }.mapTo(hashSetOf()) { it.modulePath }

    val PATH_TO_UNIQUE_NAME: Map<String, String> =
        DESCRIPTORS.associateTo(linkedMapOf()) { it.modulePath to it.uniqueName }

    val UNIQUE_NAME_TO_STEM: Map<String, String> =
        DESCRIPTORS.associateTo(linkedMapOf()) { it.uniqueName to it.sharedLibStem }

    private val ALIAS_TO_MODULE_PATH: Map<String, String> = buildMap {
        for (desc in DESCRIPTORS) {
            for (alias in desc.aliases) {
                put(alias, desc.modulePath)
            }
        }
    }

    private val DESCRIPTORS_BY_PATH: Map<String, Descriptor> =
        DESCRIPTORS.associateBy { it.modulePath }

    fun normalizeExtensionPath(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Extension modulePath must not be blank.")
        }
        return ALIAS_TO_MODULE_PATH[trimmed.lowercase()] ?: trimmed
    }

    fun requiredBuiltinModulesFor(
        enabledPaths: Set<String>,
        onRequirement: (builtinModule: String, label: String) -> Unit
    ) {
        for (desc in DESCRIPTORS) {
            if (desc.modulePath !in enabledPaths) continue
            val label = desc.requirementLabel ?: "extension:${desc.modulePath.removePrefix(":extensions:")}"
            for (mod in desc.requiredBuiltinModules) {
                onRequirement(mod, label)
            }
        }
    }

    fun additionalExtensionDependenciesFor(
        activePaths: Set<String>,
        scope: KNodeTargetScope
    ): List<String> {
        val isWeb = scope == KNodeTargetScope.WEB || scope == KNodeTargetScope.WEB_COMMON
        val extra = linkedSetOf<String>()
        for (path in activePaths) {
            val desc = DESCRIPTORS_BY_PATH[path] ?: continue
            for (depPath in desc.additionalExtensionDependencies) {
                if (isWeb && depPath in WEB_EXCLUDED_MODULE_PATHS) continue
                extra.add(depPath)
            }
        }
        return extra.toList()
    }
}
