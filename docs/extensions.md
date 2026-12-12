# First-Party Extensions (`:extensions:*`)

knode provides 19 first-party extension families (28 Gradle subprojects) under `:extensions:*`. Core modules never import extension classes directly; extensions are opted in via `knode { extensions { ... } }` and wired through `KNodeExtensionContributor` / `KNodeExtensionRegistry`.

> **Naming Convention**: Extension Gradle paths have **no dashes** (`:extensions:binarycodecs`, `:extensions:htmlparser`, `:extensions:nulllogger`, `:extensions:fetchcache`, `:extensions:aitooling`, `:extensions:socket.io:*`).

---

## 1. Extension Catalog (19 Families)

| Family | Gradle Subprojects | Native Shared Lib Stem(s) | Capabilities & Key Symbols |
| :--- | :--- | :--- | :--- |
| **Binary Codecs** | `:extensions:binarycodecs` | `knode-ext-binarycodecs` | `ByteBuffer` (`ReadableByteBuffer`, `WritableByteBuffer`, `ByteOrder`), `BinaryCodec`, `BinaryCodecRegistry`, `@BinarySerializable`, `BinaryObjectReflector`, `BinaryJson`, `BinaryPlist` (`bplist00`) |
| **IPC** | `:extensions:ipc` | `knode-ext-ipc` | Cross-platform IPC transports, FD/handle passing, lock-free SPSC SHM rings; see [**`ipc.md`**](ipc.md) |
| **HTML5 / XML Parser** | `:extensions:htmlparser` | `knode-ext-htmlparser` | `htmlparser2`-compatible streaming `HtmlTokenizer`, `HtmlParser`, `DomHandler` (`DomDocument`, `DomElement`, `DomText`, `DomComment`, `DomCdata`), 2,125+ HTML5 entities, and WHATWG `Html5TreeBuilder` (insertion modes, fragment contexts, foster parenting, Adoption Agency Algorithm, SVG/MathML integration points) |
| **WebSockets** | `:extensions:websockets:common`<br>`:extensions:websockets:client`<br>`:extensions:websockets:server` | `knode-ext-websockets-common`<br>`knode-ext-websockets-client`<br>`knode-ext-websockets-server` | RFC 6455 framing & handshake, RFC 7692 `permessage-deflate` (`WsPureDeflateEngine`), `ws://` / `wss://` `WebSocketClient` (with `WebSocketBrowserTransport` on `:web`), standalone or `WsHttpServer` muxed `WebSocketServer` + `noServer` `handleUpgrade` mode |
| **Socket.IO** | `:extensions:socket.io:common`<br>`:extensions:socket.io:client`<br>`:extensions:socket.io:server` | `knode-ext-socket-io-common`<br>`knode-ext-socket-io-client`<br>`knode-ext-socket-io-server` | Engine.IO v4 HTTP long-polling + WebSocket transport upgrade, Socket.IO v4 namespaces, rooms, adapters, middleware, binary attachments, acks |
| **FTP / FTPS** | `:extensions:ftp:common`<br>`:extensions:ftp:client`<br>`:extensions:ftp:server` | `knode-ext-ftp-common`<br>`knode-ext-ftp-client`<br>`knode-ext-ftp-server` | RFC 959 / RFC 4217 FTP & FTPS client and pluggable virtual-filesystem server with passive/active data channels |
| **Mail Protocols** | `:extensions:mail:common`<br>`:extensions:mail:smtp`<br>`:extensions:mail:imap`<br>`:extensions:mail:pop3` | `knode-ext-mail-common`<br>`knode-ext-mail-smtp`<br>`knode-ext-mail-imap`<br>`knode-ext-mail-pop3` | `SmtpClient` / `SmtpServer` (ESMTP, STARTTLS, SASL, MIME), `ImapClient` / `ImapServer` (RFC 3501/9051 + `IDLE`), `Pop3Client` / `Pop3Server` (RFC 1939 + `STLS`) |
| **MySQL** | `:extensions:mysql` | `knode-ext-mysql` | `MysqlConnection`, `MysqlPool`, `MysqlPreparedStatement`, `MysqlStreamingQuery`, `MysqlTransaction` — async MySQL 8 / MariaDB wire protocol with TLS |
| **WebRTC** | `:extensions:webrtc` | `knode-ext-webrtc` | `WebRtcPeerManager`, `RtcPeerConnection`, `RtcDataChannel`, ICE/STUN (`StunCodec`), DTLS-SRTP (`DtlsTransportSession`), SCTP DataChannels (`SctpAssociationCodec`), SDP (`SdpParser`) |
| **Gamepad** | `:extensions:gamepad` | `knode-ext-gamepad` | `GamepadManager`, `GamepadControllerHandle`, button/axis snapshots (`GamepadFrameSnapshot`), DualSense adaptive triggers/touchpad (`AdaptiveTriggerEffect`), Xbox impulse rumble, Switch HD rumble/NFC, 6-axis sensor fusion |
| **NullLogger** | `:extensions:nulllogger` | `knode-ext-nulllogger` | `NullLogger`, `LoggerLevel`, `ColoredText`, `NullLoggerBackend`, `NullLoggerFormat` — structured scoped colored logging, timers, groups, and object inspection |
| **FetchCache** | `:extensions:fetchcache` | `knode-ext-fetchcache` | `FetchCache`, `FetchCacheStore`, `MemoryFetchCacheStore`, `FsFetchCacheStore`, `CacheControl` — HTTP fetch response cache with ETag/Last-Modified revalidation |
| **AI Tooling & Agent SDK** | `:extensions:aitooling` | `knode-ext-aitooling` | `AiChatBackendClient`, `AiChatSession`, `OpenAiCompatibleBackendClient`, `AnthropicBackendClient`, `GeminiBackendClient`, streaming SSE (`KNodeAiSseTransport`), schema-typed tool calling (`AiToolDefinition`, `AiToolCall`), MCP client/server, agent loop |
| **Daemon** | `:extensions:daemon` | `knode-ext-daemon` | Shared daemon⇄daemongui bridge: IPC protocol, transports, `DaemonHost`, `DaemonIpcService`, `DaemonLaunchContract`, log/health/metrics data |
| **Location & Sensors** | `:extensions:location` | `knode-ext-location` | `LocationManager`, `LocationProvider`, geolocation coordinates & watch options (`GeolocationPositionData`), motion/orientation sensors (`DeviceMotionData`, `DeviceOrientationData`) |
| **USB / WebUSB** | `:extensions:usb` | `knode-ext-usb` | `UsbManager`, `UsbProvider`, `UsbDeviceInfo`, `UsbDeviceChooser`, control/bulk/interrupt transfers (`UsbControlTransferParams`, `UsbTransferResult`) |
| **Bluetooth / BLE** | `:extensions:bluetooth` | `knode-ext-bluetooth` | `BluetoothManager`, `BluetoothProvider`, BLE scanning (`BluetoothScanFilter`), GATT services, characteristics, descriptors, and notifications |
| **WebAuthn / FIDO2** | `:extensions:webauthn` | `knode-ext-webauthn` | `WebAuthnManager`, `WebAuthnProvider`, passkey credential creation (`WebAuthnCreateOptions`) & assertion verification (`WebAuthnGetOptions`) |
| **Data Schemas** | `:extensions:schema` | `knode-ext-schema` | `ObjectSchema`, `SchemaRegistry`, `SchemaValidator`, `SchemaDsl`, `SchemaJsonCodec`, `SchemaBinaryCodec`, reactive visibility/enabled rules (`SchemaReactiveRule`) |

---

## 2. Browser Target Compatibility & Transitive Modules

`KNodeExtensionsConfig.enabledExtensionModulePathsForTarget(scope)` automatically filters raw socket/server extensions (`:extensions:ipc`, `:extensions:websockets:server`, `:extensions:socket.io:server`, `:extensions:ftp:client`, `:extensions:ftp:server`, `:extensions:mail:smtp`, `:extensions:mail:imap`, `:extensions:mail:pop3`, `:extensions:mysql`) out of browser `WEB` targets while keeping portable `common`/`client` modules active across all targets.

When `propagateModuleDependencies = true` (default), enabling an extension automatically propagates its required `:modules:*` dependencies (and sibling extension dependencies such as `fetchcache` -> `nulllogger`, `aitooling` -> `nulllogger` + `binarycodecs` + `schema`, `daemon` -> `binarycodecs` + `ipc`, `schema` -> `binarycodecs`):
- `websockets` -> `net`, `tls`, `http`, `https`, `crypto`, `zlib`
- `socket.io` -> `http`, `https`, `url` (plus `websockets`)
- `ftp` -> `net`, `tls`, `fs`
- `mail` -> `net`, `tls`, `crypto`, `fs`
- `mysql` -> `net`, `tls`, `crypto`, `zlib`
- `webrtc` -> `dgram`, `tls`, `crypto`
- `nulllogger` -> `tty`, `util`
- `fetchcache` -> `fetch`, `fs`, `path`, `crypto`, `url`, `stream` (plus `nulllogger`)
- `aitooling` -> `http`, `https`, `fetch`, `url`, `fs`, `path`, `os`, `crypto` (plus `nulllogger`, `binarycodecs`, and `schema`)
- `daemon` -> `fs`, `path`, `os` (plus `binarycodecs` and `ipc`)
- `webauthn` -> `crypto`
