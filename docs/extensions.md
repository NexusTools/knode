# First-Party Extensions (`:extensions:*`)

knode provides 8 first-party extension families under `:extensions:*`. Core modules never import extension classes directly; extensions are opted in via `knode { extensions { ... } }` and wired through `KNodeExtensionContributor` / `KNodeExtensionRegistry`.

> **Naming Convention**: Extension Gradle paths have **no dashes** (`:extensions:binarycodecs`, `:extensions:htmlparser`, `:extensions:socket.io:*`).

---

## 1. Extension Catalog

| Family | Gradle Subprojects | Native Shared Lib Stem(s) | Capabilities & Key Symbols |
| :--- | :--- | :--- | :--- |
| **Binary Codecs** | `:extensions:binarycodecs` | `knode-ext-binarycodecs` | `ByteBuffer` (`ReadableByteBuffer`, `WritableByteBuffer`, `ByteOrder`), `BinaryCodec`, `BinaryCodecRegistry`, `@BinarySerializable`, `BinaryObjectReflector`, `BinaryJson`, `BinaryPlist` (`bplist00`) |
| **IPC** | `:extensions:ipc` | `knode-ext-ipc` | Cross-platform IPC transports, FD/handle passing, lock-free SPSC SHM rings; see [**`ipc.md`**](ipc.md) |
| **HTML5 / XML Parser** | `:extensions:htmlparser` | `knode-ext-htmlparser` | `htmlparser2`-compatible streaming `Tokenizer`, `Parser`, `DomHandler` (`DomDocument`, `DomElement`, `DomText`, `DomComment`, `DomCdata`), and 2,125+ HTML5 entities |
| **WebSockets** | `:extensions:websockets:common`<br>`:extensions:websockets:client`<br>`:extensions:websockets:server` | `knode-ext-websockets-common`<br>`knode-ext-websockets-client`<br>`knode-ext-websockets-server` | RFC 6455 framing & handshake, RFC 7692 `permessage-deflate`, `ws://` / `wss://` client, standalone or attached HTTP/HTTPS server + `noServer` upgrade mode |
| **Socket.IO** | `:extensions:socket.io:common`<br>`:extensions:socket.io:client`<br>`:extensions:socket.io:server` | `knode-ext-socket-io-common`<br>`knode-ext-socket-io-client`<br>`knode-ext-socket-io-server` | Engine.IO v4 HTTP long-polling + WebSocket transport upgrade, Socket.IO v4 namespaces, rooms, adapters, middleware, binary attachments, acks |
| **FTP / FTPS** | `:extensions:ftp:common`<br>`:extensions:ftp:client`<br>`:extensions:ftp:server` | `knode-ext-ftp-common`<br>`knode-ext-ftp-client`<br>`knode-ext-ftp-server` | RFC 959 / RFC 4217 FTP & FTPS client and pluggable virtual-filesystem server with passive/active data channels |
| **Mail Protocols** | `:extensions:mail:common`<br>`:extensions:mail:smtp`<br>`:extensions:mail:imap`<br>`:extensions:mail:pop3` | `knode-ext-mail-common`<br>`knode-ext-mail-smtp`<br>`knode-ext-mail-imap`<br>`knode-ext-mail-pop3` | `SmtpClient` / `SmtpServer` (ESMTP, STARTTLS, SASL, MIME), `ImapClient` / `ImapServer` (RFC 3501/9051 + `IDLE`), `Pop3Client` / `Pop3Server` (RFC 1939 + `STLS`) |
| **MySQL** | `:extensions:mysql` | `knode-ext-mysql` | `MysqlConnection`, `MysqlPool`, `MysqlPreparedStatement`, `MysqlStreamingQuery`, `MysqlTransaction` — async MySQL 8 / MariaDB wire protocol with TLS |

---

## 2. Browser Target Compatibility & Transitive Modules

`KNodeExtensionsConfig.enabledExtensionModulePathsForTarget(scope)` automatically filters raw socket/server extensions (`:extensions:ipc`, `:extensions:websockets:server`, `:extensions:socket.io:server`, `:extensions:ftp:client`, `:extensions:ftp:server`, `:extensions:mail:smtp`, `:extensions:mail:imap`, `:extensions:mail:pop3`, `:extensions:mysql`) out of browser `WEB` targets while keeping portable `common`/`client` modules (`binarycodecs`, `htmlparser`, `websockets:client`, `socket.io:client`) active across all targets.

When `propagateModuleDependencies = true` (default), enabling an extension automatically propagates its required `:modules:*` dependencies (for example, `websockets` requires `net`, `tls`, `http`, `https`, `crypto`, `zlib`; `mysql` requires `net`, `tls`, `crypto`, `zlib`).
