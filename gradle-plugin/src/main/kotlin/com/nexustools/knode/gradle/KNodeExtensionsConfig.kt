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
    open var aitoolingCommonEnabled: Boolean = false
    open var aitoolingOpenAiEnabled: Boolean = false
    open var aitoolingClaudeEnabled: Boolean = false
    open var aitoolingGeminiEnabled: Boolean = false
    open var aitoolingGrokEnabled: Boolean = false
    open var aitoolingLmStudioEnabled: Boolean = false
    open var aitoolingAntigravityEnabled: Boolean = false
    open var aitoolingCopilotEnabled: Boolean = false
    open var aitoolingEnabled: Boolean
        get() = aitoolingCommonEnabled
        set(value) {
            aitoolingCommonEnabled = value
        }
    open var daemonEnabled: Boolean = false
    open var locationEnabled: Boolean = false
    open var usbEnabled: Boolean = false
    open var bluetoothEnabled: Boolean = false
    open var wifiEnabled: Boolean = false
    open var serialEnabled: Boolean = false
    open var webAuthnEnabled: Boolean = false
    open var schemaEnabled: Boolean = false
    open var opcEnabled: Boolean = false
    open var astCommonEnabled: Boolean = false
    open var astKotlinEnabled: Boolean = false
    open var astJavaEnabled: Boolean = false
    open var astJavaScriptEnabled: Boolean = false
    open var astTypeScriptEnabled: Boolean = false
    open var astPhpEnabled: Boolean = false
    open var astSwiftEnabled: Boolean = false
    open var astPythonEnabled: Boolean = false
    open var astCEnabled: Boolean = false
    open var astCppEnabled: Boolean = false
    open var astObjCEnabled: Boolean = false
    open var astCSharpEnabled: Boolean = false
    open var astRustEnabled: Boolean = false
    open var astGoEnabled: Boolean = false
    open var astDartEnabled: Boolean = false
    open var astRubyEnabled: Boolean = false
    open var astSqlEnabled: Boolean = false
    open var astHtmlEnabled: Boolean = false
    open var astCssEnabled: Boolean = false
    open var astJsonEnabled: Boolean = false
    open var astYamlEnabled: Boolean = false
    open var astTomlEnabled: Boolean = false
    open var astMarkdownEnabled: Boolean = false
    open var astShellEnabled: Boolean = false
    open var astGlslEnabled: Boolean = false
    open var codeAnalysisEnabled: Boolean = false
    open var expressEnabled: Boolean = false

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
        aitoolingCommonEnabled = enabled
    }

    open fun aitoolingCommon(enabled: Boolean = true) {
        aitoolingCommonEnabled = enabled
    }

    open fun aitoolingOpenAi(enabled: Boolean = true) {
        aitoolingOpenAiEnabled = enabled
    }

    open fun aitoolingClaude(enabled: Boolean = true) {
        aitoolingClaudeEnabled = enabled
    }

    open fun aitoolingGemini(enabled: Boolean = true) {
        aitoolingGeminiEnabled = enabled
    }

    open fun aitoolingGrok(enabled: Boolean = true) {
        aitoolingGrokEnabled = enabled
    }

    open fun aitoolingLmStudio(enabled: Boolean = true) {
        aitoolingLmStudioEnabled = enabled
    }

    open fun aitoolingAntigravity(enabled: Boolean = true) {
        aitoolingAntigravityEnabled = enabled
    }

    open fun aitoolingCopilot(enabled: Boolean = true) {
        aitoolingCopilotEnabled = enabled
    }

    open fun aitoolingAllProviders() {
        aitoolingCommonEnabled = true
        aitoolingOpenAiEnabled = true
        aitoolingClaudeEnabled = true
        aitoolingGeminiEnabled = true
        aitoolingGrokEnabled = true
        aitoolingLmStudioEnabled = true
        aitoolingAntigravityEnabled = true
        aitoolingCopilotEnabled = true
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

    open fun wifi(enabled: Boolean = true) {
        wifiEnabled = enabled
    }

    open fun serial(enabled: Boolean = true) {
        serialEnabled = enabled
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

    open fun opc(enabled: Boolean = true) {
        opcEnabled = enabled
    }

    open fun ast(enabled: Boolean = true) {
        astCommonEnabled = enabled
    }

    open fun astAllLanguages() {
        astCommonEnabled = true
        astKotlinEnabled = true
        astJavaEnabled = true
        astJavaScriptEnabled = true
        astTypeScriptEnabled = true
        astPhpEnabled = true
        astSwiftEnabled = true
        astPythonEnabled = true
        astCEnabled = true
        astCppEnabled = true
        astObjCEnabled = true
        astCSharpEnabled = true
        astRustEnabled = true
        astGoEnabled = true
        astDartEnabled = true
        astRubyEnabled = true
        astSqlEnabled = true
        astHtmlEnabled = true
        astCssEnabled = true
        astJsonEnabled = true
        astYamlEnabled = true
        astTomlEnabled = true
        astMarkdownEnabled = true
        astShellEnabled = true
        astGlslEnabled = true
    }

    open fun astKotlin(enabled: Boolean = true) { astKotlinEnabled = enabled }
    open fun astJava(enabled: Boolean = true) { astJavaEnabled = enabled }
    open fun astJavaScript(enabled: Boolean = true) { astJavaScriptEnabled = enabled }
    open fun astJavascript(enabled: Boolean = true) { astJavaScriptEnabled = enabled }
    open fun astTypeScript(enabled: Boolean = true) { astTypeScriptEnabled = enabled }
    open fun astTypescript(enabled: Boolean = true) { astTypeScriptEnabled = enabled }
    open fun astPhp(enabled: Boolean = true) { astPhpEnabled = enabled }
    open fun astSwift(enabled: Boolean = true) { astSwiftEnabled = enabled }
    open fun astPython(enabled: Boolean = true) { astPythonEnabled = enabled }
    open fun astC(enabled: Boolean = true) { astCEnabled = enabled }
    open fun astCpp(enabled: Boolean = true) { astCppEnabled = enabled }
    open fun astObjC(enabled: Boolean = true) { astObjCEnabled = enabled }
    open fun astObjc(enabled: Boolean = true) { astObjCEnabled = enabled }
    open fun astCSharp(enabled: Boolean = true) { astCSharpEnabled = enabled }
    open fun astCsharp(enabled: Boolean = true) { astCSharpEnabled = enabled }
    open fun astRust(enabled: Boolean = true) { astRustEnabled = enabled }
    open fun astGo(enabled: Boolean = true) { astGoEnabled = enabled }
    open fun astDart(enabled: Boolean = true) { astDartEnabled = enabled }
    open fun astRuby(enabled: Boolean = true) { astRubyEnabled = enabled }
    open fun astSql(enabled: Boolean = true) { astSqlEnabled = enabled }
    open fun astHtml(enabled: Boolean = true) { astHtmlEnabled = enabled }
    open fun astCss(enabled: Boolean = true) { astCssEnabled = enabled }
    open fun astJson(enabled: Boolean = true) { astJsonEnabled = enabled }
    open fun astYaml(enabled: Boolean = true) { astYamlEnabled = enabled }
    open fun astToml(enabled: Boolean = true) { astTomlEnabled = enabled }
    open fun astMarkdown(enabled: Boolean = true) { astMarkdownEnabled = enabled }
    open fun astShell(enabled: Boolean = true) { astShellEnabled = enabled }
    open fun astGlsl(enabled: Boolean = true) { astGlslEnabled = enabled }

    open fun codeAnalysis(enabled: Boolean = true) {
        codeAnalysisEnabled = enabled
    }

    open fun express(enabled: Boolean = true) {
        expressEnabled = enabled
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
        aitoolingAllProviders()
        daemonEnabled = true
        locationEnabled = true
        usbEnabled = true
        bluetoothEnabled = true
        wifiEnabled = true
        serialEnabled = true
        webAuthnEnabled = true
        schemaEnabled = true
        opcEnabled = true
        astAllLanguages()
        codeAnalysisEnabled = true
        expressEnabled = true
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
            MODULE_AITOOLING_COMMON -> aitoolingCommonEnabled = true
            MODULE_AITOOLING_OPENAI -> aitoolingOpenAiEnabled = true
            MODULE_AITOOLING_CLAUDE -> aitoolingClaudeEnabled = true
            MODULE_AITOOLING_GEMINI -> aitoolingGeminiEnabled = true
            MODULE_AITOOLING_GROK -> aitoolingGrokEnabled = true
            MODULE_AITOOLING_LMSTUDIO -> aitoolingLmStudioEnabled = true
            MODULE_AITOOLING_ANTIGRAVITY -> aitoolingAntigravityEnabled = true
            MODULE_AITOOLING_COPILOT -> aitoolingCopilotEnabled = true
            MODULE_DAEMON -> daemonEnabled = true
            MODULE_LOCATION -> locationEnabled = true
            MODULE_USB -> usbEnabled = true
            MODULE_BLUETOOTH -> bluetoothEnabled = true
            MODULE_WIFI -> wifiEnabled = true
            MODULE_SERIAL -> serialEnabled = true
            MODULE_WEBAUTHN -> webAuthnEnabled = true
            MODULE_SCHEMA -> schemaEnabled = true
            MODULE_OPC -> opcEnabled = true
            MODULE_AST_COMMON -> astCommonEnabled = true
            MODULE_AST_KOTLIN -> astKotlinEnabled = true
            MODULE_AST_JAVA -> astJavaEnabled = true
            MODULE_AST_JAVASCRIPT -> astJavaScriptEnabled = true
            MODULE_AST_TYPESCRIPT -> astTypeScriptEnabled = true
            MODULE_AST_PHP -> astPhpEnabled = true
            MODULE_AST_SWIFT -> astSwiftEnabled = true
            MODULE_AST_PYTHON -> astPythonEnabled = true
            MODULE_AST_C -> astCEnabled = true
            MODULE_AST_CPP -> astCppEnabled = true
            MODULE_AST_OBJC -> astObjCEnabled = true
            MODULE_AST_CSHARP -> astCSharpEnabled = true
            MODULE_AST_RUST -> astRustEnabled = true
            MODULE_AST_GO -> astGoEnabled = true
            MODULE_AST_DART -> astDartEnabled = true
            MODULE_AST_RUBY -> astRubyEnabled = true
            MODULE_AST_SQL -> astSqlEnabled = true
            MODULE_AST_HTML -> astHtmlEnabled = true
            MODULE_AST_CSS -> astCssEnabled = true
            MODULE_AST_JSON -> astJsonEnabled = true
            MODULE_AST_YAML -> astYamlEnabled = true
            MODULE_AST_TOML -> astTomlEnabled = true
            MODULE_AST_MARKDOWN -> astMarkdownEnabled = true
            MODULE_AST_SHELL -> astShellEnabled = true
            MODULE_AST_GLSL -> astGlslEnabled = true
            MODULE_CODEANALYSIS -> codeAnalysisEnabled = true
            MODULE_EXPRESS -> expressEnabled = true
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
        val anyAiToolingProviderEnabled =
            aitoolingOpenAiEnabled || aitoolingClaudeEnabled || aitoolingGeminiEnabled ||
                aitoolingGrokEnabled || aitoolingLmStudioEnabled ||
                aitoolingAntigravityEnabled || aitoolingCopilotEnabled
        if (aitoolingCommonEnabled || anyAiToolingProviderEnabled) {
            paths.add(MODULE_NULLLOGGER)
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_SCHEMA)
            paths.add(MODULE_AITOOLING_COMMON)
        }
        if (aitoolingOpenAiEnabled) paths.add(MODULE_AITOOLING_OPENAI)
        if (aitoolingClaudeEnabled) paths.add(MODULE_AITOOLING_CLAUDE)
        if (aitoolingGeminiEnabled) paths.add(MODULE_AITOOLING_GEMINI)
        if (aitoolingGrokEnabled) paths.add(MODULE_AITOOLING_GROK)
        if (aitoolingLmStudioEnabled) paths.add(MODULE_AITOOLING_LMSTUDIO)
        if (aitoolingAntigravityEnabled) paths.add(MODULE_AITOOLING_ANTIGRAVITY)
        if (aitoolingCopilotEnabled) paths.add(MODULE_AITOOLING_COPILOT)
        if (daemonEnabled) {
            paths.add(MODULE_NULLLOGGER)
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
        if (wifiEnabled) {
            paths.add(MODULE_WIFI)
        }
        if (serialEnabled) {
            paths.add(MODULE_SERIAL)
        }
        if (webAuthnEnabled) {
            paths.add(MODULE_WEBAUTHN)
        }
        if (schemaEnabled) {
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_SCHEMA)
        }
        if (opcEnabled) {
            paths.add(MODULE_NULLLOGGER)
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_HTMLPARSER)
            paths.add(MODULE_OPC)
        }
        val anyAstLanguageEnabled =
            astKotlinEnabled || astJavaEnabled || astJavaScriptEnabled || astTypeScriptEnabled ||
                astPhpEnabled || astSwiftEnabled || astPythonEnabled || astCEnabled ||
                astCppEnabled || astObjCEnabled || astCSharpEnabled || astRustEnabled ||
                astGoEnabled || astDartEnabled || astRubyEnabled || astSqlEnabled ||
                astHtmlEnabled || astCssEnabled || astJsonEnabled || astYamlEnabled ||
                astTomlEnabled || astMarkdownEnabled || astShellEnabled || astGlslEnabled
        if (astCommonEnabled || anyAstLanguageEnabled) {
            paths.add(MODULE_AST_COMMON)
        }
        if (astKotlinEnabled) paths.add(MODULE_AST_KOTLIN)
        if (astJavaEnabled) paths.add(MODULE_AST_JAVA)
        if (astJavaScriptEnabled || astTypeScriptEnabled) paths.add(MODULE_AST_JAVASCRIPT)
        if (astTypeScriptEnabled) paths.add(MODULE_AST_TYPESCRIPT)
        if (astPhpEnabled) paths.add(MODULE_AST_PHP)
        if (astSwiftEnabled) paths.add(MODULE_AST_SWIFT)
        if (astPythonEnabled) paths.add(MODULE_AST_PYTHON)
        if (astCEnabled || astCppEnabled || astObjCEnabled) paths.add(MODULE_AST_C)
        if (astCppEnabled || astObjCEnabled) paths.add(MODULE_AST_CPP)
        if (astObjCEnabled) paths.add(MODULE_AST_OBJC)
        if (astCSharpEnabled) paths.add(MODULE_AST_CSHARP)
        if (astRustEnabled) paths.add(MODULE_AST_RUST)
        if (astGoEnabled) paths.add(MODULE_AST_GO)
        if (astDartEnabled) paths.add(MODULE_AST_DART)
        if (astRubyEnabled) paths.add(MODULE_AST_RUBY)
        if (astSqlEnabled) paths.add(MODULE_AST_SQL)
        if (astHtmlEnabled) paths.add(MODULE_AST_HTML)
        if (astCssEnabled) paths.add(MODULE_AST_CSS)
        if (astJsonEnabled) paths.add(MODULE_AST_JSON)
        if (astYamlEnabled) paths.add(MODULE_AST_YAML)
        if (astTomlEnabled) paths.add(MODULE_AST_TOML)
        if (astMarkdownEnabled) paths.add(MODULE_AST_MARKDOWN)
        if (astShellEnabled) paths.add(MODULE_AST_SHELL)
        if (astGlslEnabled) paths.add(MODULE_AST_GLSL)
        if (codeAnalysisEnabled) {
            paths.add(MODULE_AST_COMMON)
            paths.add(MODULE_NULLLOGGER)
            paths.add(MODULE_BINARY_CODECS)
            paths.add(MODULE_CODEANALYSIS)
        }
        if (expressEnabled) {
            paths.add(MODULE_NULLLOGGER)
            paths.add(MODULE_EXPRESS)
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
            !isBrowserWeb || modulePath !in KNodeBuiltinExtensionCatalog.WEB_EXCLUDED_MODULE_PATHS
        }
    }

    /**
     * Propagates transitive built-in module dependencies required by enabled extensions into [modules].
     */
    open fun applyModuleRequirements(modules: KNodeModulesConfig) {
        if (!propagateModuleDependencies) return
        val enabled = enabledExtensionModulePaths()
        KNodeBuiltinExtensionCatalog.requiredBuiltinModulesFor(enabled) { builtinModule, label ->
            modules.requireModule(builtinModule, label)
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
        const val MODULE_AITOOLING_COMMON = ":extensions:aitooling:common"
        const val MODULE_AITOOLING_OPENAI = ":extensions:aitooling:openai"
        const val MODULE_AITOOLING_CLAUDE = ":extensions:aitooling:claude"
        const val MODULE_AITOOLING_GEMINI = ":extensions:aitooling:gemini"
        const val MODULE_AITOOLING_GROK = ":extensions:aitooling:grok"
        const val MODULE_AITOOLING_LMSTUDIO = ":extensions:aitooling:lmstudio"
        const val MODULE_AITOOLING_ANTIGRAVITY = ":extensions:aitooling:antigravity"
        const val MODULE_AITOOLING_COPILOT = ":extensions:aitooling:copilot"
        const val MODULE_AITOOLING = MODULE_AITOOLING_COMMON
        const val MODULE_DAEMON = ":extensions:daemon"
        const val MODULE_LOCATION = ":extensions:location"
        const val MODULE_USB = ":extensions:usb"
        const val MODULE_BLUETOOTH = ":extensions:bluetooth"
        const val MODULE_WIFI = ":extensions:wifi"
        const val MODULE_SERIAL = ":extensions:serial"
        const val MODULE_WEBAUTHN = ":extensions:webauthn"
        const val MODULE_SCHEMA = ":extensions:schema"
        const val MODULE_OPC = ":extensions:opc"
        const val MODULE_AST_COMMON = ":extensions:ast:common"
        const val MODULE_AST_KOTLIN = ":extensions:ast:kotlin"
        const val MODULE_AST_JAVA = ":extensions:ast:java"
        const val MODULE_AST_JAVASCRIPT = ":extensions:ast:javascript"
        const val MODULE_AST_TYPESCRIPT = ":extensions:ast:typescript"
        const val MODULE_AST_PHP = ":extensions:ast:php"
        const val MODULE_AST_SWIFT = ":extensions:ast:swift"
        const val MODULE_AST_PYTHON = ":extensions:ast:python"
        const val MODULE_AST_C = ":extensions:ast:c"
        const val MODULE_AST_CPP = ":extensions:ast:cpp"
        const val MODULE_AST_OBJC = ":extensions:ast:objc"
        const val MODULE_AST_CSHARP = ":extensions:ast:csharp"
        const val MODULE_AST_RUST = ":extensions:ast:rust"
        const val MODULE_AST_GO = ":extensions:ast:go"
        const val MODULE_AST_DART = ":extensions:ast:dart"
        const val MODULE_AST_RUBY = ":extensions:ast:ruby"
        const val MODULE_AST_SQL = ":extensions:ast:sql"
        const val MODULE_AST_HTML = ":extensions:ast:html"
        const val MODULE_AST_CSS = ":extensions:ast:css"
        const val MODULE_AST_JSON = ":extensions:ast:json"
        const val MODULE_AST_YAML = ":extensions:ast:yaml"
        const val MODULE_AST_TOML = ":extensions:ast:toml"
        const val MODULE_AST_MARKDOWN = ":extensions:ast:markdown"
        const val MODULE_AST_SHELL = ":extensions:ast:shell"
        const val MODULE_AST_GLSL = ":extensions:ast:glsl"
        const val MODULE_CODEANALYSIS = ":extensions:codeanalysis"
        const val MODULE_EXPRESS = ":extensions:express"

        /**
         * Maps shorthand extension names or Gradle paths to canonical `:extensions:*` paths.
         */
        fun normalizeExtensionPath(rawPath: String): String =
            KNodeBuiltinExtensionCatalog.normalizeExtensionPath(rawPath)
    }
}
