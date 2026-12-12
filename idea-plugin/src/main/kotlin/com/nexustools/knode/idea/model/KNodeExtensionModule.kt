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
    AITOOLING(
        id = "aitooling",
        displayName = "AI Tooling & Agent SDK",
        description = "Unified multi-provider LLM, streaming SSE, tool calling, schema-typed tools, MCP, and agent loop.",
        gradleDslCall = "aitooling()",
        modulePath = ":extensions:aitooling",
        category = Category.AI,
        dependencyIds = listOf("nulllogger", "binaryCodecs", "schema")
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
