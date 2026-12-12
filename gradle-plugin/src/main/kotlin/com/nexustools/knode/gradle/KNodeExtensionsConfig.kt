package com.nexustools.knode.gradle

/**
 * DSL configuration for KNode first-party protocol, parser, codec, and IPC extensions as well as
 * downstream [requireExtension] propagation.
 */
open class KNodeExtensionsConfig {
    open var ipcEnabled: Boolean = false
    open var binaryCodecsEnabled: Boolean = false
    open var htmlparserEnabled: Boolean = false
    open var websocketsClientEnabled: Boolean = false
    open var websocketsServerEnabled: Boolean = false
    open var socketIoClientEnabled: Boolean = false
    open var socketIoServerEnabled: Boolean = false
    open var ftpClientEnabled: Boolean = false
    open var ftpServerEnabled: Boolean = false
    open var mailSmtpEnabled: Boolean = false
    open var mailImapEnabled: Boolean = false
    open var mailPop3Enabled: Boolean = false
    open var mysqlEnabled: Boolean = false
    open var webrtcEnabled: Boolean = false
    open var gamepadEnabled: Boolean = false
    open var nullloggerEnabled: Boolean = false
    open var fetchcacheEnabled: Boolean = false
    open var aitoolingEnabled: Boolean = false
    open var daemonEnabled: Boolean = false
    open var locationEnabled: Boolean = false
    open var usbEnabled: Boolean = false
    open var bluetoothEnabled: Boolean = false
    open var webAuthnEnabled: Boolean = false
    open var schemaEnabled: Boolean = false

    /**
     * Propagate transitive KNode core module requirements (e.g. `net`, `tls`, `http`) into [KNodeModulesConfig].
     */
    open var propagateModuleDependencies: Boolean = true

    protected val customModulePathsList = linkedSetOf<String>()
    protected val extensionOptionsMap = linkedMapOf<String, String>()
    protected val requiredExtensionSources = linkedMapOf<String, LinkedHashSet<String>>()

    open val customModulePaths: Set<String>
        get() = customModulePathsList.toSet()

    open val extensionOptions: Map<String, String>
        get() = extensionOptionsMap.toMap()

    open fun ipc(enabled: Boolean = true) {
        ipcEnabled = enabled
    }

    open fun binaryCodecs(enabled: Boolean = true) {
        binaryCodecsEnabled = enabled
    }

    open fun htmlparser(enabled: Boolean = true) {
        htmlparserEnabled = enabled
    }

    open fun websockets(includeServer: Boolean = false) {
        websocketsClientEnabled = true
        if (includeServer) {
            websocketsServerEnabled = true
        }
    }

    open fun websocketsClient(enabled: Boolean = true) {
        websocketsClientEnabled = enabled
    }

    open fun websocketsServer(enabled: Boolean = true) {
        websocketsServerEnabled = enabled
        if (enabled) {
            websocketsClientEnabled = true
        }
    }

    open fun socketIo(includeServer: Boolean = false) {
        socketIoClientEnabled = true
        if (includeServer) {
            socketIoServerEnabled = true
        }
    }

    open fun socketIoClient(enabled: Boolean = true) {
        socketIoClientEnabled = enabled
    }

    open fun socketIoServer(enabled: Boolean = true) {
        socketIoServerEnabled = enabled
        if (enabled) {
            socketIoClientEnabled = true
        }
    }

    open fun ftp(includeServer: Boolean = false) {
        ftpClientEnabled = true
        if (includeServer) {
            ftpServerEnabled = true
        }
    }

    open fun ftpClient(enabled: Boolean = true) {
        ftpClientEnabled = enabled
    }

    open fun ftpServer(enabled: Boolean = true) {
        ftpServerEnabled = enabled
        if (enabled) {
            ftpClientEnabled = true
        }
    }

    open fun mail(smtp: Boolean = true, imap: Boolean = false, pop3: Boolean = false) {
        mailSmtpEnabled = smtp
        mailImapEnabled = imap
        mailPop3Enabled = pop3
    }

    open fun smtp(enabled: Boolean = true) {
        mailSmtpEnabled = enabled
    }

    open fun imap(enabled: Boolean = true) {
        mailImapEnabled = enabled
    }

    open fun pop3(enabled: Boolean = true) {
        mailPop3Enabled = enabled
    }

    open fun mysql(enabled: Boolean = true) {
        mysqlEnabled = enabled
    }

    open fun webrtc(enabled: Boolean = true) {
        webrtcEnabled = enabled
    }

    open fun gamepad(enabled: Boolean = true) {
        gamepadEnabled = enabled
    }

    open fun nulllogger(enabled: Boolean = true) {
        nullloggerEnabled = enabled
    }

    open fun fetchcache(enabled: Boolean = true) {
        fetchcacheEnabled = enabled
    }

    open fun aitooling(enabled: Boolean = true) {
        aitoolingEnabled = enabled
    }

    open fun daemon(enabled: Boolean = true) {
        daemonEnabled = enabled
    }

    open fun location(enabled: Boolean = true) {
        locationEnabled = enabled
    }

    open fun usb(enabled: Boolean = true) {
        usbEnabled = enabled
    }

    open fun bluetooth(enabled: Boolean = true) {
        bluetoothEnabled = enabled
    }

    open fun webAuthn(enabled: Boolean = true) {
        webAuthnEnabled = enabled
    }

    open fun webauthn(enabled: Boolean = true) {
        webAuthnEnabled = enabled
    }

    open fun schema(enabled: Boolean = true) {
        schemaEnabled = enabled
    }

    /**
     * Enables all KNode first-party extension families.
     */
    open fun all() {
        ipcEnabled = true
        binaryCodecsEnabled = true
        htmlparserEnabled = true
        websockets(includeServer = true)
        socketIo(includeServer = true)
        ftp(includeServer = true)
        mail(smtp = true, imap = true, pop3 = true)
        mysqlEnabled = true
        webrtcEnabled = true
        gamepadEnabled = true
        nullloggerEnabled = true
        fetchcacheEnabled = true
        aitoolingEnabled = true
        daemonEnabled = true
        locationEnabled = true
        usbEnabled = true
        bluetoothEnabled = true
        webAuthnEnabled = true
        schemaEnabled = true
    }

    /**
     * Registers a custom extension module Gradle path (or Maven coordinate).
     */
    open fun custom(modulePath: String) {
        val trimmed = modulePath.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Custom extension modulePath must not be blank.")
        }
        customModulePathsList.add(trimmed)
    }

    /**
     * Requires a KNode extension module by [modulePath] on behalf of [requiredBy] (such as a GenericUI
     * extension, a KNode module helper like `modules.webSocket()`, or an application component).
     */
    open fun requireExtension(modulePath: String, requiredBy: String = "external") {
        val normalized = normalizeExtensionPath(modulePath)
        val reason = requiredBy.trim().ifEmpty { "external" }
        requiredExtensionSources.getOrPut(normalized) { linkedSetOf() }.add(reason)

        when (normalized) {
            MODULE_IPC -> ipcEnabled = true
            MODULE_BINARY_CODECS -> binaryCodecsEnabled = true
            MODULE_HTMLPARSER -> htmlparserEnabled = true
            MODULE_WEBSOCKETS_COMMON, MODULE_WEBSOCKETS_CLIENT -> websocketsClientEnabled = true
            MODULE_WEBSOCKETS_SERVER -> websockets(includeServer = true)
            MODULE_SOCKETIO_COMMON, MODULE_SOCKETIO_CLIENT -> socketIoClientEnabled = true
            MODULE_SOCKETIO_SERVER -> socketIo(includeServer = true)
            MODULE_FTP_COMMON, MODULE_FTP_CLIENT -> ftpClientEnabled = true
            MODULE_FTP_SERVER -> ftp(includeServer = true)
            MODULE_MAIL_COMMON -> {
                if (!mailSmtpEnabled && !mailImapEnabled && !mailPop3Enabled) {
                    mailSmtpEnabled = true
                }
            }
            MODULE_MAIL_SMTP -> mailSmtpEnabled = true
            MODULE_MAIL_IMAP -> mailImapEnabled = true
            MODULE_MAIL_POP3 -> mailPop3Enabled = true
            MODULE_MYSQL -> mysqlEnabled = true
            MODULE_WEBRTC -> webrtcEnabled = true
            MODULE_GAMEPAD -> gamepadEnabled = true
            MODULE_NULLLOGGER -> nullloggerEnabled = true
            MODULE_FETCHCACHE -> fetchcacheEnabled = true
            MODULE_AITOOLING -> aitoolingEnabled = true
            MODULE_DAEMON -> daemonEnabled = true
            MODULE_LOCATION -> locationEnabled = true
            MODULE_USB -> usbEnabled = true
            MODULE_BLUETOOTH -> bluetoothEnabled = true
            MODULE_WEBAUTHN -> webAuthnEnabled = true
            MODULE_SCHEMA -> schemaEnabled = true
            else -> custom(normalized)
        }
    }

    /**
     * Records a string configuration option consumed by extension contributors or generated bootstraps.
     */
    open fun option(key: String, value: Any?) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) {
            throw IllegalArgumentException("Extension option key must not be blank.")
        }
        if (value == null) {
            extensionOptionsMap.remove(trimmedKey)
        } else {
            extensionOptionsMap[trimmedKey] = value.toString()
        }
    }

    /**
     * Batch-records string options.
     */
    open fun options(entries: Map<String, Any?>) {
        for ((k, v) in entries) {
            option(k, v)
        }
    }

    /**
     * Returns reasons tracked via [requireExtension] for a given module path.
     */
    open fun requiredBy(modulePath: String): Set<String> =
        requiredExtensionSources[normalizeExtensionPath(modulePath)]?.toSet().orEmpty()

    /**
     * Returns all tracked extension requirements keyed by module path.
     */
    open fun trackedRequirements(): Map<String, Set<String>> =
        requiredExtensionSources.mapValues { it.value.toSet() }

    /**
     * Returns the full expanded set of enabled extension Gradle paths across common/client/server modules.
     */
    open fun enabledExtensionModulePaths(): LinkedHashSet<String> {
        val paths = linkedSetOf<String>()
        if (ipcEnabled) paths.add(MODULE_IPC)
        if (binaryCodecsEnabled) paths.add(MODULE_BINARY_CODECS)
        if (htmlparserEnabled) paths.add(MODULE_HTMLPARSER)

        if (websocketsClientEnabled || websocketsServerEnabled || socketIoClientEnabled || socketIoServerEnabled) {
            paths.add(MODULE_WEBSOCKETS_COMMON)
        }
        if (websocketsClientEnabled || socketIoClientEnabled) {
            paths.add(MODULE_WEBSOCKETS_CLIENT)
        }
        if (websocketsServerEnabled || socketIoServerEnabled) {
            paths.add(MODULE_WEBSOCKETS_SERVER)
        }

        if (socketIoClientEnabled || socketIoServerEnabled) {
            paths.add(MODULE_SOCKETIO_COMMON)
        }
        if (socketIoClientEnabled) {
            paths.add(MODULE_SOCKETIO_CLIENT)
        }
        if (socketIoServerEnabled) {
            paths.add(MODULE_SOCKETIO_SERVER)
        }

        if (ftpClientEnabled || ftpServerEnabled) {
            paths.add(MODULE_FTP_COMMON)
        }
        if (ftpClientEnabled) {
            paths.add(MODULE_FTP_CLIENT)
        }
        if (ftpServerEnabled) {
            paths.add(MODULE_FTP_SERVER)
        }

        if (mailSmtpEnabled || mailImapEnabled || mailPop3Enabled) {
            paths.add(MODULE_MAIL_COMMON)
        }
        if (mailSmtpEnabled) paths.add(MODULE_MAIL_SMTP)
        if (mailImapEnabled) paths.add(MODULE_MAIL_IMAP)
        if (mailPop3Enabled) paths.add(MODULE_MAIL_POP3)

        if (mysqlEnabled) {
            paths.add(MODULE_MYSQL)
        }
        if (webrtcEnabled) {
            paths.add(MODULE_WEBRTC)
        }
        if (gamepadEnabled) {
            paths.add(MODULE_GAMEPAD)
        }
        if (nullloggerEnabled) {
            paths.add(MODULE_NULLLOGGER)
        }
        if (fetchcacheEnabled) {
            paths.add(MODULE_NULLLOGGER)
            paths.add(MODULE_FETCHCACHE)
        }
        if (aitoolingEnabled) {
            paths.add(MODULE_NULLLOGGER)
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_SCHEMA)
            paths.add(MODULE_AITOOLING)
        }
        if (daemonEnabled) {
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_IPC)
            paths.add(MODULE_DAEMON)
        }
        if (locationEnabled) {
            paths.add(MODULE_LOCATION)
        }
        if (usbEnabled) {
            paths.add(MODULE_USB)
        }
        if (bluetoothEnabled) {
            paths.add(MODULE_BLUETOOTH)
        }
        if (webAuthnEnabled) {
            paths.add(MODULE_WEBAUTHN)
        }
        if (schemaEnabled) {
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_SCHEMA)
        }

        for (extra in customModulePathsList) {
            paths.add(extra)
        }
        return paths
    }

    /**
     * Filters [enabledExtensionModulePaths] to modules compatible with [targetScope].
     *
     * Raw server/socket protocol modules (`ftp:client/server`, `mail:smtp/imap/pop3`, `mysql`,
     * `websockets:server`, `socket.io:server`, and `ipc`) are excluded from browser [KNodeTargetScope.WEB]
     * source sets while portable common/client modules remain available across all targets.
     */
    open fun enabledExtensionModulePathsForTarget(targetScope: KNodeTargetScope): List<String> {
        val isBrowserWeb = targetScope == KNodeTargetScope.WEB || targetScope == KNodeTargetScope.WEB_COMMON
        return enabledExtensionModulePaths().filter { modulePath ->
            if (!isBrowserWeb) {
                true
            } else {
                when (modulePath) {
                    MODULE_IPC,
                    MODULE_WEBSOCKETS_SERVER,
                    MODULE_SOCKETIO_SERVER,
                    MODULE_FTP_CLIENT,
                    MODULE_FTP_SERVER,
                    MODULE_MAIL_SMTP,
                    MODULE_MAIL_IMAP,
                    MODULE_MAIL_POP3,
                    MODULE_MYSQL -> false
                    else -> true
                }
            }
        }
    }

    /**
     * Propagates transitive built-in module dependencies required by enabled extensions into [modules].
     */
    open fun applyModuleRequirements(modules: KNodeModulesConfig) {
        if (!propagateModuleDependencies) return
        val enabled = enabledExtensionModulePaths()
        if (MODULE_WEBSOCKETS_COMMON in enabled || MODULE_WEBSOCKETS_CLIENT in enabled || MODULE_WEBSOCKETS_SERVER in enabled) {
            modules.requireModule("net", "extension:websockets")
            modules.requireModule("tls", "extension:websockets")
            modules.requireModule("http", "extension:websockets")
            modules.requireModule("https", "extension:websockets")
            modules.requireModule("crypto", "extension:websockets")
            modules.requireModule("zlib", "extension:websockets")
        }
        if (MODULE_SOCKETIO_CLIENT in enabled || MODULE_SOCKETIO_SERVER in enabled) {
            modules.requireModule("http", "extension:socket.io")
            modules.requireModule("https", "extension:socket.io")
            modules.requireModule("url", "extension:socket.io")
        }
        if (MODULE_FTP_CLIENT in enabled || MODULE_FTP_SERVER in enabled) {
            modules.requireModule("net", "extension:ftp")
            modules.requireModule("tls", "extension:ftp")
            modules.requireModule("fs", "extension:ftp")
        }
        if (MODULE_MAIL_SMTP in enabled || MODULE_MAIL_IMAP in enabled || MODULE_MAIL_POP3 in enabled) {
            modules.requireModule("net", "extension:mail")
            modules.requireModule("tls", "extension:mail")
            modules.requireModule("crypto", "extension:mail")
            modules.requireModule("fs", "extension:mail")
        }
        if (MODULE_MYSQL in enabled) {
            modules.requireModule("net", "extension:mysql")
            modules.requireModule("tls", "extension:mysql")
            modules.requireModule("crypto", "extension:mysql")
            modules.requireModule("zlib", "extension:mysql")
        }
        if (MODULE_WEBRTC in enabled) {
            modules.requireModule("dgram", "extension:webrtc")
            modules.requireModule("tls", "extension:webrtc")
            modules.requireModule("crypto", "extension:webrtc")
        }
        if (MODULE_NULLLOGGER in enabled) {
            modules.requireModule("tty", "extension:nulllogger")
            modules.requireModule("util", "extension:nulllogger")
        }
        if (MODULE_FETCHCACHE in enabled) {
            modules.requireModule("fetch", "extension:fetchcache")
            modules.requireModule("fs", "extension:fetchcache")
            modules.requireModule("path", "extension:fetchcache")
            modules.requireModule("crypto", "extension:fetchcache")
            modules.requireModule("url", "extension:fetchcache")
            modules.requireModule("stream", "extension:fetchcache")
        }
        if (MODULE_AITOOLING in enabled) {
            modules.requireModule("http", "extension:aitooling")
            modules.requireModule("https", "extension:aitooling")
            modules.requireModule("fetch", "extension:aitooling")
            modules.requireModule("url", "extension:aitooling")
            modules.requireModule("fs", "extension:aitooling")
            modules.requireModule("path", "extension:aitooling")
            modules.requireModule("os", "extension:aitooling")
            modules.requireModule("crypto", "extension:aitooling")
        }
        if (MODULE_DAEMON in enabled) {
            modules.requireModule("fs", "extension:daemon")
            modules.requireModule("path", "extension:daemon")
            modules.requireModule("os", "extension:daemon")
        }
        if (MODULE_WEBAUTHN in enabled) {
            modules.requireModule("crypto", "extension:webauthn")
        }
    }

    /**
     * Resolves static Kotlin provider registrar calls (if any) generated into target bootstraps.
     */
    open fun providerInstallerCallsForBackend(
        backendScope: KNodeTargetScope,
        baseName: String = "",
        generatedPackageName: String = ""
    ): List<String> = emptyList()

    companion object {
        const val MODULE_IPC = ":extensions:ipc"
        const val MODULE_BINARY_CODECS = ":extensions:binarycodecs"
        const val MODULE_HTMLPARSER = ":extensions:htmlparser"
        const val MODULE_WEBSOCKETS_COMMON = ":extensions:websockets:common"
        const val MODULE_WEBSOCKETS_CLIENT = ":extensions:websockets:client"
        const val MODULE_WEBSOCKETS_SERVER = ":extensions:websockets:server"
        const val MODULE_SOCKETIO_COMMON = ":extensions:socket.io:common"
        const val MODULE_SOCKETIO_CLIENT = ":extensions:socket.io:client"
        const val MODULE_SOCKETIO_SERVER = ":extensions:socket.io:server"
        const val MODULE_FTP_COMMON = ":extensions:ftp:common"
        const val MODULE_FTP_CLIENT = ":extensions:ftp:client"
        const val MODULE_FTP_SERVER = ":extensions:ftp:server"
        const val MODULE_MAIL_COMMON = ":extensions:mail:common"
        const val MODULE_MAIL_SMTP = ":extensions:mail:smtp"
        const val MODULE_MAIL_IMAP = ":extensions:mail:imap"
        const val MODULE_MAIL_POP3 = ":extensions:mail:pop3"
        const val MODULE_MYSQL = ":extensions:mysql"
        const val MODULE_WEBRTC = ":extensions:webrtc"
        const val MODULE_GAMEPAD = ":extensions:gamepad"
        const val MODULE_NULLLOGGER = ":extensions:nulllogger"
        const val MODULE_FETCHCACHE = ":extensions:fetchcache"
        const val MODULE_AITOOLING = ":extensions:aitooling"
        const val MODULE_DAEMON = ":extensions:daemon"
        const val MODULE_LOCATION = ":extensions:location"
        const val MODULE_USB = ":extensions:usb"
        const val MODULE_BLUETOOTH = ":extensions:bluetooth"
        const val MODULE_WEBAUTHN = ":extensions:webauthn"
        const val MODULE_SCHEMA = ":extensions:schema"

        /**
         * Maps shorthand extension names or Gradle paths to canonical `:extensions:*` paths.
         */
        fun normalizeExtensionPath(rawPath: String): String {
            val trimmed = rawPath.trim()
            if (trimmed.isEmpty()) {
                throw IllegalArgumentException("Extension modulePath must not be blank.")
            }
            return when (trimmed.lowercase()) {
                "ipc" -> MODULE_IPC
                "binarycodecs", "binary-codecs" -> MODULE_BINARY_CODECS
                "htmlparser" -> MODULE_HTMLPARSER
                "websockets", "websockets:client", "websockets-client" -> MODULE_WEBSOCKETS_CLIENT
                "websockets:common" -> MODULE_WEBSOCKETS_COMMON
                "websockets:server" -> MODULE_WEBSOCKETS_SERVER
                "socket.io", "socketio", "socket.io:client" -> MODULE_SOCKETIO_CLIENT
                "socket.io:common" -> MODULE_SOCKETIO_COMMON
                "socket.io:server" -> MODULE_SOCKETIO_SERVER
                "ftp", "ftp:client" -> MODULE_FTP_CLIENT
                "ftp:common" -> MODULE_FTP_COMMON
                "ftp:server" -> MODULE_FTP_SERVER
                "mail", "mail:common" -> MODULE_MAIL_COMMON
                "mail:smtp", "smtp" -> MODULE_MAIL_SMTP
                "mail:imap", "imap" -> MODULE_MAIL_IMAP
                "mail:pop3", "pop3" -> MODULE_MAIL_POP3
                "mysql" -> MODULE_MYSQL
                "webrtc" -> MODULE_WEBRTC
                "gamepad" -> MODULE_GAMEPAD
                "nulllogger" -> MODULE_NULLLOGGER
                "fetchcache" -> MODULE_FETCHCACHE
                "aitooling" -> MODULE_AITOOLING
                "daemon" -> MODULE_DAEMON
                "location", "geolocation" -> MODULE_LOCATION
                "usb", "webusb" -> MODULE_USB
                "bluetooth", "ble" -> MODULE_BLUETOOTH
                "webauthn", "passkey", "fido2" -> MODULE_WEBAUTHN
                "schema" -> MODULE_SCHEMA
                else -> trimmed
            }
        }
    }
}
