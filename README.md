# knode

**knode** (`com.nexustools.knode`) is a pure Kotlin Multiplatform Node.js v20+ runtime, standard module suite, and systems framework spanning JVM, Android, iOS/iPadOS, macOS, Windows, Linux, Browser (JS/Wasm), and Node.js (JS/Wasm) on Kotlin `2.5.0`, Gradle `9.9.3`, AGP `9.5.3`, Android SDK `37`, and JaCoCo `0.8.16`.

See [**`ARCHITECTURE.md`**](ARCHITECTURE.md) for the architectural specification and [**`AGENTS.md`**](AGENTS.md) for engineering rules.

---

## Target & Layer Matrix

| Layer | KMP Targets | Role |
| :--- | :--- | :--- |
| **`:common`** | `jvm`, `android`, `ios*`, `macos*`, `mingwX64`, `linux*`, `js`, `wasmJs` | `KNode` entry point, `KNodePromise<T>`, 6-phase `KNodeEventLoop`, `KNodeBuffer`, `KNodeEventEmitter`, `KNodeProcess`, `KNodeException`, module APIs, `KNodeModuleRegistry`, `KNodeDynamicLibraryLoader` |
| **`:system`** | `jvm`, `android`, `ios*`, `macos*`, `mingwX64`, `linux*` | Shared OS runtime, `KNodeIoDispatcher`, pure-Kotlin zlib, HTTP/1.1 + HTTP/2 + HPACK, RFC 1035 DNS |
| **`:jvm`** | `jvm`, `android` | Plain headless JVM runtime (`jvmOnlyMain` JDK 11+, `jvmSharedMain` API 24+), NIO2/JCA, `Class.forName` loader (zero `java.awt`/`javax.swing`) |
| **`:apple`** | `macosArm64`, `macosX64`, `iosArm64`, `iosSimulatorArm64` | Darwin Foundation/GCD timers, `dlopen`/`dlsym` loader, shared Apple OS hooks |
| **`:desktop`** | `jvm`, `mingwX64`, `linuxX64`, `linuxArm64`, `macosArm64`, `macosX64` | Win32 IOCP/`LoadLibraryW`, Linux `epoll`/`dlopen`, macOS desktop runtime |
| **`:mobile`** | `android`, `iosArm64`, `iosSimulatorArm64` | Android `Context`/SAF/`FileObserver`/`DnsResolver`, iOS sandbox & `NWPathMonitor` |
| **`:web`** | `js { browser() }`, `wasmJs { browser() }` | 1:1 Web APIs (`fetch`, `URL`, WebStreams, `crypto.subtle`, OPFS/FSA, `WebSocket`, `CompressionStream`) |
| **`:nodejs`** | `js { nodejs() }`, `wasmJs { nodejs() }` | 1:1 lazy `process.getBuiltinModule("node:*")` / `require("node:*")` delegation (`@JsFun` WasmJs-safe) |

---

## Built-In Modules (35) & Extensions (19 Families / 28 Subprojects)

- **35 Built-In `:modules:*` Subprojects**: `fs`, `path`, `os`, `stream`, `net`, `tls`, `dgram`, `dns`, `http`, `https`, `http2`, `crypto`, `zlib`, `url`, `querystring`, `punycode`, `util`, `string-decoder`, `assert`, `timers`, `console`, `tty`, `child-process`, `worker-threads`, `cluster`, `readline`, `perf-hooks`, `async-hooks`, `diagnostics-channel`, `vm`, `v8`, `inspector`, `module`, `fetch`, `webstreams`.
  - Consumer apps opt in only to required modules and load them **immediately** (`lazyLoadModules = false` default).
  - NJS's NodeJS mode enables `all()` with `lazyLoadModules = true` so `knode-mod-<mod>.dll`/`.so`/`.dylib` load dynamically on `require("node:*")` / `require("fs")`.
  - Blocking TCP accept/read/write loops in `:modules:net` run on `netBlockingDispatcher` (`Dispatchers.IO` on JVM/Android/Native, `Dispatchers.Default` on JS/Wasm) to avoid starving `Dispatchers.Default`.
- **19 First-Party `:extensions:*` Families (28 Subprojects)**:
  - **Codecs, Parsers, & Schemas**: `:extensions:binarycodecs` (`ByteBuffer`, `@BinarySerializable`, `BinaryJson`, `BinaryPlist`), `:extensions:htmlparser` (WHATWG `Html5TreeBuilder` + streaming `HtmlTokenizer`/`HtmlParser`), `:extensions:schema` (`@SchemaData`, DSL, reactive rules, JSON/Binary codecs)
  - **IPC, Logging, & System**: `:extensions:ipc` (Named Pipes w/ DACL, `AF_UNIX` w/ `SO_PEERCRED`, macOS XPC, JDK FFM, Android Binder, `:nodejs` pipes, FD passing, lock-free SPSC SHM rings), `:extensions:nulllogger` (structured scoped colored logging & inspection), `:extensions:daemon` (shared `daemon⇄daemongui` IPC bridge & launch contract), `:extensions:webauthn` (WebAuthn & FIDO2 passkeys)
  - **Realtime & Networking**: `:extensions:fetchcache` (HTTP fetch response cache with memory/disk storage & revalidation), `:extensions:websockets:{common,client,server}` (RFC 6455 / 7692), `:extensions:socket.io:{common,client,server}` (Engine.IO v4 + Socket.IO v4), `:extensions:webrtc` (ICE/STUN/TURN, DTLS-SRTP, SCTP DataChannels), `:extensions:ftp:{common,client,server}` (FTP / FTPS), `:extensions:mail:{common,smtp,imap,pop3}` (SMTP, IMAP4, POP3), `:extensions:mysql` (Async MySQL 8 / MariaDB client & pool)
  - **AI & Device Hardware**: `:extensions:aitooling` (multi-provider LLM, streaming SSE, schema-typed tool calling, MCP, agent loop), `:extensions:gamepad` (controller discovery, axes, haptics/triggers), `:extensions:location` (geolocation & motion/orientation sensors), `:extensions:usb` (USB/WebUSB transfers), `:extensions:bluetooth` (BLE scanning & GATT)

---

## Gradle DSL & Quick Start

Apply the Gradle plugin (`com.nexustools.knode`) in a consumer project and opt in to only the backends, built-in Node.js modules, and extensions your app requires:

```kotlin
plugins {
    kotlin("multiplatform")
    id("com.nexustools.knode")
}

knode {
    app {
        appId = "com.example.service"
        baseName = "exampleService"
    }
    backends {
        jvm()
        windows()
        linux()
        macos()
    }
    modules {
        fs()
        path()
        http()
        https()
        crypto()
        // lazyLoadModules = false (default: immediate load & link of opted-in modules)
    }
    extensions {
        binaryCodecs()
        ipc()
        websockets(includeServer = true)
    }
}
```

Run unified multiplatform tests from `src/commonJest/kotlin` (and `src/<target>Jest/kotlin` / `src/jest/kotlin`) via root `:jest` (`jest(Platform)(Arch)?`, zero JUnit / zero `kotlin.test`):

```bash
# Run all host-runnable Jest targets and verify zero JUnit / kotlin.test usage
./gradlew jest verifyKNodeJestOnlyTests

# Target-specific runs
./gradlew jestJvm
./gradlew jestWindowsX64
./gradlew jestNodeJs

# Optional JaCoCo (0.8.16) + V8/CDP LCOV + merged root coverage reports
./gradlew jestJvm jestCoverageReport -PkjestCoverage=true
./gradlew jest jestCoverageReportMerged -PkjestCoverage=true

# Optional Kotlin/Native LLVM LCOV coverage
./gradlew jestWindowsX64 -PkjestNativeCoverage=true
```

Run upstream Node.js conformance suites against NJS + `knode`:

```bash
./gradlew :conformance:nodejs-suite:jestJvm \
  -Pknode.nodejs.tier=tier1 \
  -Pknode.njs.executable=/path/to/njs-node \
  -Pknode.nodejs.testRoot=/path/to/extern/node/test
```

---

## Documentation Guides

- [**Core Modules & Event Loop**](docs/core-modules.md) — 35 built-in Node.js modules, `KNodePromise<T>`, 6-phase `KNodeEventLoop`, `:web` & `:nodejs` 1:1 mappings, cross-platform crypto, and `netBlockingDispatcher`.
- [**Lazy Shared Libraries**](docs/lazy-shared-libraries.md) — `klib.*`, `knode.*`, `knode-mod-<mod>.*`, `knode-ext-<ext>.*`, `knode-jest.*`, consumer immediate loading vs. NJS `lazyLoadModules = true`.
- [**IPC Extension**](docs/ipc.md) — Cross-platform IPC transports, FD passing, lock-free SHM rings, and migration from GenericUI's old `:extensions:ipc`.
- [**Extensions**](docs/extensions.md) — Detailed guide to all 19 `:extensions:*` families (28 subprojects) and browser compatibility filtering.
- [**Jest Testing Framework**](docs/jest.md) — `:jest:core`, `:jest:cli`, `:jest:gradle-plugin`, `@JestSuite`, `jest(Platform)(Arch)?` tasks, `JestJUnitXmlReporter`, matchers, async `.resolves`/`.rejects`, mocks, fake timers, and snapshots.
- [**Node.js Conformance Suite**](docs/nodejs-conformance.md) — `:conformance:nodejs-suite` running upstream `extern/node/test` suites against NJS + `knode` via `jestJvm`.
- [**Gradle Plugin & SPI**](docs/gradle-plugin.md) — `KNodeGradlePlugin`, `KNodeSettingsPlugin`, `KNodeNativeSharedLibraryCatalog`, `KNodeExtensionContributor`, and DSL reference.
- [**IntelliJ IDEA Plugin**](docs/idea-plugin.md) — Open `:idea-plugin` project wizard, target/module manager, and extension hooks used by GenericUI.
