# knode — System Architecture Specification

Architectural blueprint for **knode** (`com.nexustools.knode`), a pure KMP Node.js-compatible runtime and systems framework. See [**`AGENTS.md`**](AGENTS.md) for mandatory rules and [**`README.md`**](README.md) for usage guides.

## 1. Core Layer & Backend Matrix

| Layer | KMP Targets | Primary Responsibility |
| :--- | :--- | :--- |
| **`:common`** | `jvm`, `android`, `ios*`, `macos*`, `mingwX64`, `linux*`, `js`, `wasmJs` | `KNode`, `KNodePromise<T>`, 6-phase `KNodeEventLoop`, `KNodeBuffer`, `KNodeEventEmitter`, `KNodeProcess`, `KNodeException`, module contracts, registries |
| **`:system`** | `jvm`, `android`, `ios*`, `macos*`, `mingwX64`, `linux*` | Shared OS runtime, `KNodeIoDispatcher`, pure-Kotlin zlib/HTTP1+2/HPACK/DNS engines |
| **`:jvm`** | `jvm`, `android` | Plain headless JVM runtime hooks, NIO/async channels, `Class.forName` loader (zero AWT/Swing) |
| **`:apple`** | `macosArm64`, `macosX64`, `iosArm64`, `iosSimulatorArm64`, `iosX64` | Darwin Foundation/GCD timers, `dlopen`/`dlsym` loader, shared Apple OS hooks |
| **`:desktop`** | `jvm`, `mingwX64`, `linuxX64`, `linuxArm64`, `macosArm64`, `macosX64` | Win32 IOCP, Linux `epoll`, macOS desktop host runtime |
| **`:mobile`** | `android`, `iosArm64`, `iosSimulatorArm64`, `iosX64` | Android Context/SAF/DnsResolver hooks, iOS sandbox & network monitoring |
| **`:web`** | `js { browser() }`, `wasmJs { browser() }` | 1:1 Web APIs (`fetch`, `URL`, WebStreams, `crypto.subtle`, OPFS/FSA, `WebSocket`, `CompressionStream`) |
| **`:nodejs`** | `js { nodejs() }`, `wasmJs { nodejs() }` | 1:1 lazy `node:*` built-in interop (`WasmJs`-safe) |

## 2. Async Runtime, Crypto, & Opt-In Shared Library Topology

- **Async Runtime**: `KNodePromise<T>` integrates Promises/A+ semantics and coroutine `.await()` with the 6-phase `KNodeEventLoop` (`TIMERS`, `PENDING_CALLBACKS`, `IDLE_PREPARE`, `POLL`, `CHECK`, `CLOSE_CALLBACKS`), offloading blocking OS/socket I/O onto bounded dispatchers while preserving reentrant `runOnce()` safety.
- **Cross-Platform Crypto (`:modules:crypto`)**: Delegates to Win32 CNG (+ RFC 8032 Ed25519), OpenSSL EVP on Linux, Apple Security/CommonCrypto, JCA on JVM/Android, and `crypto.subtle` (+ pure-Kotlin SHA fallbacks) on `:web`.
- **35 Built-In `:modules:*` & Opt-In Packaging**: Each Node.js API is an isolated subproject (`:modules:fs`, `:modules:net`, `:modules:http`, etc.). Native desktop builds split artifacts into 6 topological tiers (`klib`, `knode`, desktop host, per-module `knode-mod-*`, per-extension `knode-ext-*`, and `knode-jest`) with symlink-safe staging. Consumer apps link only enabled modules (`lazyLoadModules = false`); NJS enables all 35 with `lazyLoadModules = true` for `require()`-time loading. JVM/Android/iOS/Web/NodeJS embed only enabled modules.

## 3. Unified `jest`, Conformance, Extensions, & Plugins

| Area | Subprojects & Capabilities |
| :--- | :--- |
| **Unified Testing** | `:jest:core`, `:jest:cli`, `:jest:gradle-plugin` (`KJestGradlePlugin`, `KJestExecTask`, `JestJUnitXmlReporter`). Author `@JestSuite` + `jestSuite(...)` in `src/commonJest/kotlin`, `src/<target>Jest/kotlin`, and `src/jest/kotlin` (zero JUnit/`kotlin.test`). Registers canonical `jest(Platform)(Arch)?` tasks (`jest`, `jestJvm`, `jestAndroid`, `jestWindows{X64}`, `jestLinux{X64,Arm64}`, `jestMacos{Arm64,X64}`, `jestIos{SimulatorArm64,Arm64,X64}`, `jestNode{Js,WasmJs}`, `jestWeb{Js,WasmJs}`, `jestCoverageReport` [`-PkjestCoverage=true` JaCoCo `0.8.16`/LCOV, `-PkjestNativeCoverage=true` LLVM], `verifyKNodeJestOnlyTests`). Emits JUnit XML to `build/test-results/<taskName>/`. `KJestExecTask.bootstrapMainClass` allows downstream runners (e.g., GenericUI Android `RoboElectricBootstrapMain`) to wrap execution. |
| **Conformance** | `:conformance:nodejs-suite` runs upstream Node.js tests under `@JestSuite` against NJS + `knode` via `jest*` tasks. |
| **Extensions (28)** | `:extensions:binarycodecs`, `ipc`, `htmlparser`, `nulllogger`, `fetchcache`, `websockets:{common,client,server}`, `socket.io:{common,client,server}`, `ftp:{common,client,server}`, `mail:{common,smtp,imap,pop3}`, `mysql`, `webrtc`, `gamepad`, `aitooling`, `daemon`, `location`, `usb`, `bluetooth`, `webauthn`, `schema`. |
| **Open Plugins** | `:gradle-plugin` (`KNodeGradlePlugin`, `KNodeSettingsPlugin`, `KNodeNativeSharedLibraryCatalog`, `KNodeExtensionContributor` SPI) and `:idea-plugin` provide extensible base classes for `GenericUI`. |

## 4. Documentation Map

- [**Core Modules & Event Loop**](docs/core-modules.md) | [**Lazy Shared Libraries**](docs/lazy-shared-libraries.md) | [**IPC**](docs/ipc.md) | [**Extensions**](docs/extensions.md)
- [**Jest Runner**](docs/jest.md) | [**Node.js Conformance**](docs/nodejs-conformance.md) | [**Gradle Plugin**](docs/gradle-plugin.md) | [**IDEA Plugin**](docs/idea-plugin.md)
