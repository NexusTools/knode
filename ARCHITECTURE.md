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

## 2. Design Philosophy — Direct 1:1, As Close to the Metal as Possible

All modules in **knode** follow a strict **direct-to-target, zero-abstraction-tax** architecture:

- **Zero-Overhead 1:1 Mapping on `:web` & `:nodejs` (`js` + `wasmJs`)**: Strictly headless JS global functions (`setTimeout`, `clearTimeout`, `setInterval`, `clearInterval`, `setImmediate`, `clearImmediate`, `queueMicrotask`, `structuredClone`, `atob`, `btoa`, `encodeURI`, `decodeURI`, `encodeURIComponent`, `decodeURIComponent`, `parseInt`, `parseFloat`, `isNaN`, `isFinite`) and headless built-in classes (`JSON`, `Date`, `RegExp`, `RegExpMatch`, `URL`, `URLSearchParams`, `Headers`, `Blob`, `FormData`, `FormDataEntry`, `AbortController`, `AbortSignal`, `Event`, `EventTarget`, `TextEncoder`, `TextDecoder`, `Performance`, and ECMA-262 Error types `JsError`/`TypeError`/`RangeError`/`SyntaxError`/`ReferenceError`/`URIError`/`AggregateError`) compile directly to `actual external fun` / `actual external class` on `js` and single-`externref` `@JsFun` externals on `wasmJs` — zero wrapper classes, registries, locks, or eager copies, preserving `instanceof globalThis.<Class>` identity. Browser-only DOM/window/storage APIs are excluded.
- **Direct OS / Native & Pure-Kotlin System Execution**: On JVM, Android, and Native (`mingwX64`, `linux*`, `apple`), operations delegate directly to native OS primitives (Win32 IOCP/CNG, Linux `epoll`/OpenSSL, Darwin GCD/Security, JVM NIO/JCA) or execute inside dedicated pure-Kotlin tight loops with zero intermediate compatibility layers.
- **Plain Natural Values (No Wrapper DOMs)**: Public APIs accept and return native plain types rather than synthetic AST/DOM wrapper hierarchies. For example, `JSON` exposes only `JSON.parse(text: Any?, reviver?): Any?` (returning `null`, `Boolean`, `String`, `Int` when integral and in range excluding `-0` or `Double`, `MutableMap<String, Any?>`, and `MutableList<Any?>`) and `JSON.stringify(value: Any?, replacer?, space?): String?`, throwing typed JS errors (`SyntaxError`, `TypeError`). On JS/Wasm, collections are O(1) lazy zero-copy views (`JsObjectMapView`, `JsArrayListView`) backed directly by the native JS object/array.
- **Cache-Friendly Raw Data Layouts**: Performance-critical pipelines store flat Struct-of-Arrays primitives (`IntArray`/`ByteArray`, e.g., `TokenBuffer.wrapRawArrays`), pre-size output buffers from input length to eliminate mid-pass reallocations, use zero-copy string slices and scalar locals instead of heap/field reads inside hot loops, and forbid lambda/boxing allocations on hot paths.
- **Fail-Fast Contracts**: Unsupported capabilities and invalid inputs raise typed `KNodeException` / JS error subclasses immediately; silent catch blocks, stubs, and canned fallbacks are prohibited (see [**`AGENTS.md`**](AGENTS.md)).

## 3. Jump-Table Parsing System

Lexing and structured text parsing across **knode** avoid chains of conditional branches and sparse `when (char)` switches (which compile to binary-search `lookupswitch` instructions):

- **256-Entry Context-Routed Dispatch**: For each lexer/parser context (`ctx`), an incoming Latin-1 code unit (`c in 0..255`) indexes directly into a flat 256-entry route table (`route = routes[(ctx shl 8) or c]`), with a dedicated per-context non-Latin-1 route for `c > 255`. The resulting dense contiguous route IDs `0..N-1` dispatch through a contiguous `when (route)` loop that compiles directly to a single O(1) JVM `tableswitch { // 0 to N }` (and equivalent LLVM/Wasm jump tables). Sparse `when (char)` is forbidden in hot main loops.
- **Core Lexing Primitives (`:extensions:ast:common` — `com.nexustools.knode.ast.lex`)**:
  - `LexRouteTable` & `LexRouteTableBuilder`: Compiles per-context 256-entry `ByteArray` Latin-1 route tables plus non-Latin-1 catch-all routes.
  - `LexCharClassTable`: 256-entry bitmask classification with inline `scanWhile` run scanners.
  - `KeywordDfa` & `KeywordDfaBuilder`: Compact table-driven DFA for O(keyword-length) keyword recognition (case-sensitive and case-insensitive) without substring allocations.
  - `TokenBuffer.wrapRawArrays`: Zero-copy Struct-of-Arrays wrapper over `IntArray` kinds, starts, ends, and flags.
- **System Engine Consumers**: All 24 `:extensions:ast:<lang>` lexers and `:common`'s system `JSON` engine (`SystemJsonTables`, iterative explicit-stack `SystemJsonParser` constructing plain Kotlin containers/scalars directly, `JsonKeyCache`, Clinger `POW10` number fast path, and `128`-entry ASCII escape-table serializer).
- **Verification Gates**: Bytecode inspection via `javap -c -p` must emit `tableswitch { // 0 to N }` on every main dispatch loop, enforced alongside warm-JVM throughput gates in `jvmJest` suites (`JSON.parse` & `JSON.stringify` ≥ 100 MB/s; JS/TS/Kotlin/PHP tokenize ≥ 100 MB/s & parse ≥ 50 MB/s; remaining AST languages tokenize ≥ 50 MB/s).

## 4. Async Runtime, Crypto, & Opt-In Shared Library Topology

- **Async Runtime**: `KNodePromise<T>` integrates Promises/A+ semantics and coroutine `.await()` with the 6-phase `KNodeEventLoop` (`TIMERS`, `PENDING_CALLBACKS`, `IDLE_PREPARE`, `POLL`, `CHECK`, `CLOSE_CALLBACKS`), offloading blocking OS/socket I/O onto bounded dispatchers while preserving reentrant `runOnce()` safety.
- **Cross-Platform Crypto (`:modules:crypto`)**: Delegates to Win32 CNG (+ RFC 8032 Ed25519), OpenSSL EVP on Linux, Apple Security/CommonCrypto, JCA on JVM/Android, and `crypto.subtle` (+ pure-Kotlin SHA fallbacks) on `:web`.
- **35 Built-In `:modules:*` & Opt-In Packaging**: Each Node.js API is an isolated subproject (`:modules:fs`, `:modules:net`, `:modules:http`, etc.). Native desktop builds split artifacts into 6 topological tiers (`klib`, `knode`, desktop host, per-module `knode-mod-*`, per-extension `knode-ext-*`, and `knode-jest`) with symlink-safe staging. Consumer apps link only enabled modules (`lazyLoadModules = false`); NJS enables all 35 with `lazyLoadModules = true` for `require()`-time loading. JVM/Android/iOS/Web/NodeJS embed only enabled modules.

## 5. Unified `jest`, Conformance, Extensions, & Plugins

| Area | Subprojects & Capabilities |
| :--- | :--- |
| **Unified Testing** | `:jest:core`, `:jest:cli`, `:jest:gradle-plugin` (`KJestGradlePlugin`, `KJestExecTask`, `JestJUnitXmlReporter`). Author `@JestSuite` + `jestSuite(...)` in `src/commonJest/kotlin`, `src/<target>Jest/kotlin`, and `src/jest/kotlin` (zero JUnit/`kotlin.test`). Registers canonical `jest(Platform)(Arch)?` tasks (`jest`, `jestJvm`, `jestAndroid`, `jestWindows{X64}`, `jestLinux{X64,Arm64}`, `jestMacos{Arm64,X64}`, `jestIos{SimulatorArm64,Arm64,X64}`, `jestNode{Js,WasmJs}`, `jestWeb{Js,WasmJs}`, `jestCoverageReport` [`-PkjestCoverage=true` JaCoCo `0.8.16`/LCOV, `-PkjestNativeCoverage=true` LLVM], `verifyKNodeJestOnlyTests`). Emits JUnit XML to `build/test-results/<taskName>/`. `KJestExecTask.bootstrapMainClass` allows downstream runners (e.g., GenericUI Android `RoboElectricBootstrapMain`) to wrap execution. |
| **Conformance** | `:conformance:nodejs-suite` runs upstream Node.js tests under `@JestSuite` against NJS + `knode` via `jest*` tasks. |
| **Extensions** | `:extensions:ast:{common,<24 languages>}`, `codeanalysis`, `express`, `binarycodecs`, `ipc`, `htmlparser`, `nulllogger`, `fetchcache`, `websockets:{common,client,server}`, `socket.io:{common,client,server}`, `ftp:{common,client,server}`, `mail:{common,smtp,imap,pop3}`, `mysql`, `webrtc`, `gamepad`, `aitooling:{common,openai,claude,gemini,grok,lmstudio,antigravity,copilot}`, `daemon`, `location`, `usb`, `bluetooth`, `webauthn`, `schema`. |
| **Open Plugins** | `:gradle-plugin` (`KNodeGradlePlugin`, `KNodeSettingsPlugin`, `KNodeNativeSharedLibraryCatalog`, `KNodeExtensionContributor` SPI) and `:idea-plugin` provide extensible base classes for `GenericUI`. |

## 6. Documentation Map

- [**Core Modules & Event Loop**](docs/core-modules.md) | [**Lazy Shared Libraries**](docs/lazy-shared-libraries.md) | [**IPC**](docs/ipc.md) | [**Extensions**](docs/extensions.md)
- [**Jest Runner**](docs/jest.md) | [**Node.js Conformance**](docs/nodejs-conformance.md) | [**Gradle Plugin**](docs/gradle-plugin.md) | [**IDEA Plugin**](docs/idea-plugin.md)
