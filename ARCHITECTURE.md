# knode — System Architecture Specification (`ARCHITECTURE.md`)

Architectural blueprint for **knode** (`com.nexustools.knode`), a pure Kotlin Multiplatform Node.js v20+ runtime and systems framework. See [**`AGENTS.md`**](AGENTS.md) for mandatory engineering rules and [**`README.md`**](README.md) for documentation guides.

---

## 1. Target & Backend Matrix

| Layer / Module | KMP Targets | Primary Responsibility |
| :--- | :--- | :--- |
| **`:common`** | `jvm`, `android`, `ios*`, `macos*`, `mingwX64`, `linux*`, `js`, `wasmJs` | `KNode`, `KNodePromise<T>`, 6-phase `KNodeEventLoop`, `KNodeBuffer`, `KNodeEventEmitter`, `KNodeProcess`, `KNodeException`, module contracts (`com.nexustools.knode.api.*`), `KNodeModuleRegistry`, `KNodeDynamicLibraryLoader` |
| **`:system`** | `jvm`, `android`, `ios*`, `macos*`, `mingwX64`, `linux*` | Shared OS runtime, `KNodeIoDispatcher`, pure-Kotlin zlib/HTTP1+2/HPACK/RFC 1035 DNS engines |
| **`:jvm`** | `jvm`, `android` (`jvmSharedMain` API 24+, `jvmOnlyMain` JDK 11+) | Plain headless JVM runtime hooks, NIO/async channels, `Class.forName` loader (**zero `java.awt`/`javax.swing`**) |
| **`:apple`** | `macosArm64`, `macosX64`, `iosArm64`, `iosSimulatorArm64` | Darwin Foundation/GCD timers, `dlopen`/`dlsym` loader, shared Apple OS hooks |
| **`:desktop`** | `jvm`, `mingwX64`, `linuxX64`, `linuxArm64`, `macosArm64`, `macosX64` | Win32 IOCP/`LoadLibraryW`, Linux `epoll`/`dlopen`, macOS desktop runtime |
| **`:mobile`** | `android`, `iosArm64`, `iosSimulatorArm64` | Android Context/SAF/FileObserver/DnsResolver hooks, iOS sandbox & `NWPathMonitor` |
| **`:web`** | `js { browser() }`, `wasmJs { browser() }` | 1:1 Web APIs (`fetch`, `URL`, WebStreams, `crypto.subtle`, OPFS/FSA, `WebSocket`, `CompressionStream`) |
| **`:nodejs`** | `js { nodejs() }`, `wasmJs { nodejs() }` | 1:1 lazy `process.getBuiltinModule("node:*")` / `require("node:*")` interop (`@JsFun` WasmJs-safe) |

---

## 2. Async Runtime & Non-Blocking Networking

- **`KNodePromise<T>`**: Promises/A+ container integrated with `KNodeEventLoop` microtasks and Kotlin coroutines (`.await()`, `then`, `catchError`, `finallyDo`, `all`, `allSettled`, `race`, `any`, `withResolvers`, `async`).
- **`KNodeEventLoop`**: 6-phase libuv-aligned loop (`TIMERS`, `PENDING_CALLBACKS`, `IDLE_PREPARE`, `POLL`, `CHECK`, `CLOSE_CALLBACKS`) draining `nextTick` and Promise microtasks between phases.
- **Socket Dispatcher Isolation (`:modules:net`)**: Blocking TCP accept/read/write loops run on `netBlockingDispatcher` (`Dispatchers.IO` on JVM/Android/Native; `Dispatchers.Default` on JS/Wasm) so concurrent sockets cannot starve `Dispatchers.Default`.

---

## 3. Per-Module Shared Library & Consumer Opt-In Topology

Each built-in Node.js API lives in its own Gradle subproject (`:modules:fs`, `:modules:path`, ..., 35 total):

- **Native Desktop (`mingwX64`, `linuxX64`, `linuxArm64`, `macos*`)**: `KNodeNativeSharedLibraryCatalog` + `KNodeBuildNativeSharedLibsTask` package core targets into `knode.dll` (`libknode.so`/`libknode.dylib`), desktop host into `knode-windows`/`knode-linux`/`knode-macos`, each built-in module into `knode-mod-<mod>.dll`/`.so`/`.dylib`, each extension into `knode-ext-<ext>.dll`/`.so`/`.dylib`, and `:jest` into `knode-jest.dll`/`.so`/`.dylib`.
  - **Consumer Mode (`lazyLoadModules = false`, default)**: Consumer `build.gradle.kts` / IDEA plugin selects only needed modules/extensions (`knode { modules { fs(); path(); http() } }`). Only enabled libraries are built, shipped, and **linked/loaded immediately**.
  - **NJS NodeJS Mode (`lazyLoadModules = true`)**: NJS enables `all()` modules so all 35 `knode-mod-*` shared libraries ship beside `knode` + `njs` without static import linkage into `njs`, loading each module dynamically on `require()` via `LoadLibraryW`/`dlopen` + `@CName("knode_mod_<ident>_register")`.
- **JVM, Android, iOS, Web, NodeJS**: Enabled `:modules:*` and `:extensions:*` embed directly into the JAR/APK/iOS/JS-Wasm bundle (omitting unused modules). On `:nodejs`, each wrapper resolves `node:<mod>` lazily on first access.

---

## 4. Root `:jest`, Conformance, Extensions, & Open Plugins

- **Root Testing (`:jest:core`, `:jest:cli`, `:jest:gradle-plugin`)**: Full Jest API (`describe`/`it`/`test`, `expect` + asymmetric matchers, `.resolves`/`.rejects`, mocks, fake timers driving `KNodeEventLoop`, snapshots, TeamCity/JSON/HTML reporters) across all KMP targets with zero JUnit.
- **Node.js Conformance (`:conformance:nodejs-suite`)**: Runs upstream Node.js tests (`extern/node/test`) across 21 suites in 3 tiers against the NJS + `knode` launcher (never host `node`).
- **First-Party Extensions (`:extensions:*`)**:
  - `:extensions:binarycodecs` (`ByteBuffer`, `@BinarySerializable`, `BinaryJson`, `BinaryPlist`)
  - `:extensions:ipc` (Win32 Named Pipes w/ user-SID DACL, `AF_UNIX` w/ `SO_PEERCRED`, macOS XPC, JDK 22+ FFM + JEP 380, Android Binder, `:nodejs` pipes, `DuplicateHandle`/`SCM_RIGHTS` FD passing, lock-free SPSC SHM rings)
  - `:extensions:htmlparser` (`htmlparser2`-compatible streaming HTML5/XML parser, 2,125+ entities)
  - `:extensions:websockets:{common,client,server}` (RFC 6455 + `permessage-deflate`, `ws://`/`wss://`, `noServer`)
  - `:extensions:socket.io:{common,client,server}` (Engine.IO v4 polling/WS upgrade + Socket.IO v4 binary events/rooms)
  - `:extensions:ftp:{common,client,server}`, `:extensions:mail:{common,smtp,imap,pop3}`, `:extensions:mysql`
- **Extensible Tooling**: `:gradle-plugin` (`KNodeGradlePlugin`, `KNodeSettingsPlugin`, `KNodeNativeSharedLibraryCatalog`, `KNodeExtensionContributor` SPI) and `:idea-plugin` provide open base classes extended by `GenericUI`.

---

## 5. Documentation Map

- [**Core Modules & Event Loop**](docs/core-modules.md) | [**Lazy Shared Libraries**](docs/lazy-shared-libraries.md) | [**IPC**](docs/ipc.md) | [**Extensions**](docs/extensions.md)
- [**Jest Runner**](docs/jest.md) | [**Node.js Conformance**](docs/nodejs-conformance.md) | [**Gradle Plugin**](docs/gradle-plugin.md) | [**IDEA Plugin**](docs/idea-plugin.md)
