package com.nexustools.knode.idea.model

/**
 * First-party KNode extension modules selectable in IDE target management dialogs and project wizards.
 */
enum class KNodeExtensionModule(
    val id: String,
    val displayName: String,
    val description: String,
    val gradleDslCall: String,
    val modulePath: String,
    val category: Category,
    val browserWebCompatible: Boolean = true,
    val dependencyIds: List<String> = emptyList()
) {
    IPC(
        id = "ipc",
        displayName = "Inter-Process Communication (IPC)",
        description = "Typed cross-process channels, packet framing, and multiplexed services.",
        gradleDslCall = "ipc()",
        modulePath = ":extensions:ipc",
        category = Category.CORE_AND_CODECS,
        browserWebCompatible = false
    ),
    BINARY_CODECS(
        id = "binaryCodecs",
        displayName = "Binary Codecs (BJSON & Bplist)",
        description = "BinaryJson, BinaryPlist (bplist00), and zero-copy ByteBuffer streams.",
        gradleDslCall = "binaryCodecs()",
        modulePath = ":extensions:binarycodecs",
        category = Category.CORE_AND_CODECS
    ),
    HTMLPARSER(
        id = "htmlparser",
        displayName = "HTML5 / XML Streaming Parser",
        description = "htmlparser2-compatible Tokenizer, Parser, DomHandler, and 2,125+ HTML5 entities.",
        gradleDslCall = "htmlparser()",
        modulePath = ":extensions:htmlparser",
        category = Category.PARSERS
    ),
    WEBSOCKETS(
        id = "websockets",
        displayName = "WebSockets Client (RFC 6455 / 7692)",
        description = "Multiplatform WebSocket client with permessage-deflate and subprotocol negotiation.",
        gradleDslCall = "websockets()",
        modulePath = ":extensions:websockets:client",
        category = Category.REALTIME
    ),
    WEBSOCKETS_SERVER(
        id = "websocketsServer",
        displayName = "WebSockets Server",
        description = "RFC 6455 WebSocket server standalone or attached to KNode http/https servers.",
        gradleDslCall = "websocketsServer()",
        modulePath = ":extensions:websockets:server",
        category = Category.REALTIME,
        browserWebCompatible = false,
        dependencyIds = listOf("websockets")
    ),
    SOCKETIO(
        id = "socketIo",
        displayName = "Socket.IO v4 Client",
        description = "Engine.IO v4 polling/WebSocket transport, binary attachments, acks, and reconnect.",
        gradleDslCall = "socketIo()",
        modulePath = ":extensions:socket.io:client",
        category = Category.REALTIME,
        dependencyIds = listOf("websockets")
    ),
    SOCKETIO_SERVER(
        id = "socketIoServer",
        displayName = "Socket.IO v4 Server",
        description = "Namespaces, rooms, adapters, middleware, and live polling-to-WebSocket upgrades.",
        gradleDslCall = "socketIoServer()",
        modulePath = ":extensions:socket.io:server",
        category = Category.REALTIME,
        browserWebCompatible = false,
        dependencyIds = listOf("socketIo", "websocketsServer")
    ),
    FTP(
        id = "ftp",
        displayName = "FTP / FTPS Client",
        description = "RFC 959/4217 FTP/FTPS client with passive/active channels and streaming transfers.",
        gradleDslCall = "ftp()",
        modulePath = ":extensions:ftp:client",
        category = Category.PROTOCOLS,
        browserWebCompatible = false
    ),
    FTP_SERVER(
        id = "ftpServer",
        displayName = "FTP / FTPS Server",
        description = "Pluggable virtual filesystem FTP/FTPS server.",
        gradleDslCall = "ftpServer()",
        modulePath = ":extensions:ftp:server",
        category = Category.PROTOCOLS,
        browserWebCompatible = false,
        dependencyIds = listOf("ftp")
    ),
    MAIL_SMTP(
        id = "smtp",
        displayName = "Mail SMTP (Client & Server)",
        description = "ESMTP + STARTTLS + SASL + MIME message client and server.",
        gradleDslCall = "smtp()",
        modulePath = ":extensions:mail:smtp",
        category = Category.PROTOCOLS,
        browserWebCompatible = false
    ),
    MAIL_IMAP(
        id = "imap",
        displayName = "Mail IMAP4 (Client & Server)",
        description = "RFC 3501/9051 IMAP4 client and server with IDLE push notifications.",
        gradleDslCall = "imap()",
        modulePath = ":extensions:mail:imap",
        category = Category.PROTOCOLS,
        browserWebCompatible = false
    ),
    MAIL_POP3(
        id = "pop3",
        displayName = "Mail POP3 (Client & Server)",
        description = "RFC 1939 POP3 client and server with STLS support.",
        gradleDslCall = "pop3()",
        modulePath = ":extensions:mail:pop3",
        category = Category.PROTOCOLS,
        browserWebCompatible = false
    ),
    MYSQL(
        id = "mysql",
        displayName = "MySQL v10 Client & Pool",
        description = "Async MySQL 8/MariaDB wire client, prepared statements, streaming rows, and pooling.",
        gradleDslCall = "mysql()",
        modulePath = ":extensions:mysql",
        category = Category.DATABASES,
        browserWebCompatible = false
    ),
    WEBRTC(
        id = "webrtc",
        displayName = "WebRTC (PeerConnection & DataChannels)",
        description = "ICE/STUN/TURN, DTLS-SRTP, SCTP DataChannels, and PeerConnection signaling.",
        gradleDslCall = "webrtc()",
        modulePath = ":extensions:webrtc",
        category = Category.NETWORK
    ),
    GAMEPAD(
        id = "gamepad",
        displayName = "Gamepad & Controller Input",
        description = "Cross-platform gamepad/controller discovery, button/axis polling, and haptics.",
        gradleDslCall = "gamepad()",
        modulePath = ":extensions:gamepad",
        category = Category.INPUT
    ),
    NULLLOGGER(
        id = "nulllogger",
        displayName = "NullLogger (Structured Colored Logging)",
        description = "Structured scoped logger with ANSI/browser/OS backends, timers, groups, and object inspection.",
        gradleDslCall = "nulllogger()",
        modulePath = ":extensions:nulllogger",
        category = Category.SYSTEM
    ),
    FETCHCACHE(
        id = "fetchcache",
        displayName = "FetchCache (HTTP Disk/Memory Cache)",
        description = "HTTP fetch response cache with memory/disk storage, ETag/Last-Modified revalidation, and Cache-Control.",
        gradleDslCall = "fetchcache()",
        modulePath = ":extensions:fetchcache",
        category = Category.NETWORK,
        dependencyIds = listOf("nulllogger")
    ),
    AITOOLING_COMMON(
        id = "aitooling",
        displayName = "AI Tooling & Agent SDK (Common)",
        description = "Unified multi-provider LLM, streaming SSE, tool calling, schema-typed tools, MCP, orchestrator, and multi-subagent coordination.",
        gradleDslCall = "aitooling()",
        modulePath = ":extensions:aitooling:common",
        category = Category.AI,
        dependencyIds = listOf("nulllogger", "binaryCodecs", "schema")
    ),
    AITOOLING_OPENAI(
        id = "aitoolingOpenAi",
        displayName = "AI Provider: OpenAI & Custom OpenAI",
        description = "OpenAI and custom OpenAI-compatible chat/streaming/reasoning provider adapter.",
        gradleDslCall = "aitoolingOpenAi()",
        modulePath = ":extensions:aitooling:openai",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    AITOOLING_CLAUDE(
        id = "aitoolingClaude",
        displayName = "AI Provider: Anthropic Claude",
        description = "Claude and custom Anthropic Messages API streaming/thinking provider adapter.",
        gradleDslCall = "aitoolingClaude()",
        modulePath = ":extensions:aitooling:claude",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    AITOOLING_GEMINI(
        id = "aitoolingGemini",
        displayName = "AI Provider: Google Gemini (API Key)",
        description = "Google Gemini API-key chat/streaming/thinking provider adapter.",
        gradleDslCall = "aitoolingGemini()",
        modulePath = ":extensions:aitooling:gemini",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    AITOOLING_GROK(
        id = "aitoolingGrok",
        displayName = "AI Provider: xAI Grok",
        description = "xAI Grok streaming and reasoning provider adapter.",
        gradleDslCall = "aitoolingGrok()",
        modulePath = ":extensions:aitooling:grok",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    AITOOLING_LMSTUDIO(
        id = "aitoolingLmStudio",
        displayName = "AI Provider: LM Studio",
        description = "Local LM Studio OpenAI-compatible streaming and model discovery adapter.",
        gradleDslCall = "aitoolingLmStudio()",
        modulePath = ":extensions:aitooling:lmstudio",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    AITOOLING_ANTIGRAVITY(
        id = "aitoolingAntigravity",
        displayName = "AI Provider: Antigravity Bridges",
        description = "Antigravity Connect HTTP+JSON, agy CLI, and Python SDK bridges.",
        gradleDslCall = "aitoolingAntigravity()",
        modulePath = ":extensions:aitooling:antigravity",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    AITOOLING_COPILOT(
        id = "aitoolingCopilot",
        displayName = "AI Provider: GitHub Copilot Chat",
        description = "VS Code GitHub Copilot Device Auth, token exchange, and streaming chat adapter.",
        gradleDslCall = "aitoolingCopilot()",
        modulePath = ":extensions:aitooling:copilot",
        category = Category.AI,
        dependencyIds = listOf("aitooling")
    ),
    DAEMON(
        id = "daemon",
        displayName = "Background Daemon & Service",
        description = "Shared daemon⇄daemongui bridge: IPC protocol, transports, DaemonHost, DaemonIpcService, DaemonLaunchContract, and log/health/metrics data.",
        gradleDslCall = "daemon()",
        modulePath = ":extensions:daemon",
        category = Category.SYSTEM
    ),
    LOCATION(
        id = "location",
        displayName = "Geolocation & GPS",
        description = "Cross-platform location, GPS/GNSS coordinates, geofencing, and heading sensors.",
        gradleDslCall = "location()",
        modulePath = ":extensions:location",
        category = Category.DEVICE
    ),
    USB(
        id = "usb",
        displayName = "USB & WebUSB Devices",
        description = "Cross-platform USB device enumeration, bulk/interrupt/control transfers, and hotplug.",
        gradleDslCall = "usb()",
        modulePath = ":extensions:usb",
        category = Category.DEVICE
    ),
    BLUETOOTH(
        id = "bluetooth",
        displayName = "Bluetooth & BLE GATT",
        description = "Cross-platform Bluetooth Low Energy scanning, GATT services, characteristics, and notifications.",
        gradleDslCall = "bluetooth()",
        modulePath = ":extensions:bluetooth",
        category = Category.DEVICE
    ),
    WEBAUTHN(
        id = "webAuthn",
        displayName = "WebAuthn & Passkeys (FIDO2)",
        description = "Passkey / FIDO2 credential registration, assertion verification, and platform authenticators.",
        gradleDslCall = "webAuthn()",
        modulePath = ":extensions:webauthn",
        category = Category.SYSTEM
    ),
    SCHEMA(
        id = "schema",
        displayName = "Typed Data Schemas & Codegen",
        description = "@SchemaData compile-time descriptors, JSON/Binary codecs, validation, and reactive conditions.",
        gradleDslCall = "schema()",
        modulePath = ":extensions:schema",
        category = Category.DATA,
        dependencyIds = listOf("binaryCodecs")
    ),
    AST_COMMON(
        id = "ast",
        displayName = "AST Core & Language Registry",
        description = "Zero-allocation KMP lexer/parser primitives, flat CST arena, and AstLanguageRegistry.",
        gradleDslCall = "ast()",
        modulePath = ":extensions:ast:common",
        category = Category.PARSERS
    ),
    AST_KOTLIN(
        id = "astKotlin",
        displayName = "AST Parser: Kotlin",
        description = "Kotlin lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astKotlin()",
        modulePath = ":extensions:ast:kotlin",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_JAVA(
        id = "astJava",
        displayName = "AST Parser: Java",
        description = "Java lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astJava()",
        modulePath = ":extensions:ast:java",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_JAVASCRIPT(
        id = "astJavaScript",
        displayName = "AST Parser: JavaScript",
        description = "ECMAScript/JSX lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astJavaScript()",
        modulePath = ":extensions:ast:javascript",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_TYPESCRIPT(
        id = "astTypeScript",
        displayName = "AST Parser: TypeScript",
        description = "TypeScript/TSX lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astTypeScript()",
        modulePath = ":extensions:ast:typescript",
        category = Category.PARSERS,
        dependencyIds = listOf("ast", "astJavaScript")
    ),
    AST_PHP(
        id = "astPhp",
        displayName = "AST Parser: PHP",
        description = "PHP 8 lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astPhp()",
        modulePath = ":extensions:ast:php",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_SWIFT(
        id = "astSwift",
        displayName = "AST Parser: Swift",
        description = "Swift lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astSwift()",
        modulePath = ":extensions:ast:swift",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_PYTHON(
        id = "astPython",
        displayName = "AST Parser: Python",
        description = "Python indentation lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astPython()",
        modulePath = ":extensions:ast:python",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_C(
        id = "astC",
        displayName = "AST Parser: C",
        description = "C11/C23 lexer, preprocessor, parser, CST, and outline symbols.",
        gradleDslCall = "astC()",
        modulePath = ":extensions:ast:c",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_CPP(
        id = "astCpp",
        displayName = "AST Parser: C++",
        description = "C++20/23 lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astCpp()",
        modulePath = ":extensions:ast:cpp",
        category = Category.PARSERS,
        dependencyIds = listOf("ast", "astC")
    ),
    AST_OBJC(
        id = "astObjC",
        displayName = "AST Parser: Objective-C / C++",
        description = "Objective-C / Objective-C++ lexer, parser, CST, and outline symbols.",
        gradleDslCall = "astObjC()",
        modulePath = ":extensions:ast:objc",
        category = Category.PARSERS,
        dependencyIds = listOf("ast", "astC", "astCpp")
    ),
    AST_CSHARP(
        id = "astCSharp",
        displayName = "AST Parser: C#",
        description = "C# lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astCSharp()",
        modulePath = ":extensions:ast:csharp",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_RUST(
        id = "astRust",
        displayName = "AST Parser: Rust",
        description = "Rust lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astRust()",
        modulePath = ":extensions:ast:rust",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_GO(
        id = "astGo",
        displayName = "AST Parser: Go",
        description = "Go lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astGo()",
        modulePath = ":extensions:ast:go",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_DART(
        id = "astDart",
        displayName = "AST Parser: Dart",
        description = "Dart lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astDart()",
        modulePath = ":extensions:ast:dart",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_RUBY(
        id = "astRuby",
        displayName = "AST Parser: Ruby",
        description = "Ruby lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astRuby()",
        modulePath = ":extensions:ast:ruby",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_SQL(
        id = "astSql",
        displayName = "AST Parser: SQL",
        description = "SQL lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astSql()",
        modulePath = ":extensions:ast:sql",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_HTML(
        id = "astHtml",
        displayName = "AST Parser: HTML",
        description = "HTML5/XML AST lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astHtml()",
        modulePath = ":extensions:ast:html",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_CSS(
        id = "astCss",
        displayName = "AST Parser: CSS / SCSS",
        description = "CSS/SCSS lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astCss()",
        modulePath = ":extensions:ast:css",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_JSON(
        id = "astJson",
        displayName = "AST Parser: JSON / JSONC",
        description = "JSON/JSONC lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astJson()",
        modulePath = ":extensions:ast:json",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_YAML(
        id = "astYaml",
        displayName = "AST Parser: YAML",
        description = "YAML lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astYaml()",
        modulePath = ":extensions:ast:yaml",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_TOML(
        id = "astToml",
        displayName = "AST Parser: TOML",
        description = "TOML lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astToml()",
        modulePath = ":extensions:ast:toml",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_MARKDOWN(
        id = "astMarkdown",
        displayName = "AST Parser: Markdown",
        description = "Markdown block/inline AST lexer, parser, CST, and outline symbols.",
        gradleDslCall = "astMarkdown()",
        modulePath = ":extensions:ast:markdown",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_SHELL(
        id = "astShell",
        displayName = "AST Parser: Shell",
        description = "POSIX/Bash shell lexer, parser, CST, diagnostics, and outline symbols.",
        gradleDslCall = "astShell()",
        modulePath = ":extensions:ast:shell",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    AST_GLSL(
        id = "astGlsl",
        displayName = "AST Parser: GLSL",
        description = "GLSL shader lexer, preprocessor, parser, CST, and outline symbols.",
        gradleDslCall = "astGlsl()",
        modulePath = ":extensions:ast:glsl",
        category = Category.PARSERS,
        dependencyIds = listOf("ast")
    ),
    CODE_ANALYSIS(
        id = "codeAnalysis",
        displayName = "Code Analysis & Indexing",
        description = "Workspace-scale AST indexing, symbol resolution, and cross-file diagnostics.",
        gradleDslCall = "codeAnalysis()",
        modulePath = ":extensions:codeanalysis",
        category = Category.PARSERS,
        dependencyIds = listOf("ast", "nulllogger", "binaryCodecs")
    );

    enum class Category(val title: String) {
        CORE_AND_CODECS("Core & Codecs"),
        PARSERS("Parsers"),
        REALTIME("WebSockets & Socket.IO"),
        NETWORK("Networking & Real-Time"),
        PROTOCOLS("FTP & Mail Protocols"),
        DATABASES("Databases"),
        AI("AI & LLM SDKs"),
        INPUT("Hardware & Input"),
        SYSTEM("System & Daemon"),
        DEVICE("Hardware & Devices"),
        DATA("Data & Schemas")
    }

    /**
     * Checks whether this extension supports at least one backend in [targets].
     */
    fun supportsAny(targets: Set<KNodeTargetBackend>): Boolean {
        if (browserWebCompatible) return true
        return targets.any { it != KNodeTargetBackend.WEB }
    }

    companion object {
        fun expandDependencies(selected: Set<KNodeExtensionModule>): LinkedHashSet<KNodeExtensionModule> {
            val result = linkedSetOf<KNodeExtensionModule>()
            fun visit(item: KNodeExtensionModule) {
                if (item in result) return
                for (depId in item.dependencyIds) {
                    val dep = findByIdOrNull(depId) ?: continue
                    visit(dep)
                }
                result.add(item)
            }
            for (item in selected) {
                visit(item)
            }
            return result
        }

        fun findByIdOrNull(id: String): KNodeExtensionModule? =
            values().firstOrNull {
                it.id.equals(id.trim(), ignoreCase = true) ||
                    it.modulePath.equals(id.trim(), ignoreCase = true) ||
                    it.gradleDslCall.equals(id.trim(), ignoreCase = true)
            }
    }
}
