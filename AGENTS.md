# knode — Engineering & Agent Rules (`AGENTS.md`)

Mandatory rules for engineers and AI agents working in `knode`. See [**`ARCHITECTURE.md`**](ARCHITECTURE.md) for topology and design.

---

## 1. File Layout & API Discipline

1. **One Public Type Per `.kt` File**: Every Kotlin source file exports at most one public top-level `class`, `interface`, `object`, or `enum class` named identically to `<TypeName>.kt` (excluding classless DSL files). Extract option bags, models, enums, and error subclasses into dedicated files.
2. **Single Canonical API (Zero Shims or Aliases)**: Never add `typealias`es, duplicate wrapper getters/functions, or deprecated compatibility shims. Update all call sites directly to one canonical API.
3. **Encapsulate Native & JS Bindings**: Platform peer implementations, Win32/POSIX/Darwin C-interop helpers, and JS/Wasm `@JsFun` / `external` bridges stay `internal`, `protected`, or `private`—never exposed on public consumer APIs.
4. **1:1 Runtime Delegation**: `:nodejs` maps 1:1 directly to native Node.js built-ins via lazy `process.getBuiltinModule`/`require("node:<mod>")`; `:web` maps 1:1 directly to Web APIs (`fetch`, `URL`, `WebStreams`, `crypto.subtle`, OPFS/FSA, `WebSocket`, `CompressionStream`); OS targets call genuine OS APIs (`Win32`/`IOCP`/`Schannel`/`CNG`, `POSIX`/`epoll`/OpenSSL, Darwin Foundation/GCD/`Network.framework`/`Security`, JDK NIO2/Sockets/JCA).

---

## 2. Fail-Fast Diagnostics, Zero Fast-Paths, & Honest Testing

1. **Zero Silent Error Consumption**: Never swallow failures with `runCatching`, empty `catch`, or silent no-ops. Fail fast using typed `KNodeException` subclasses (`KNodeSystemException`, `KNodeUnsupportedCapabilityException`, `KNodeModuleNotEnabledException`).
2. **Zero App-, Class-, Host-, or Path-Specific Fast-Paths**: Never branch filesystem, networking, DNS, IPC, or module loading on consumer app names, hardcoded file paths, or test hostnames.
3. **Honest Cross-Target Tests**: Every test enforces explicit timeouts (`120s`), runs via root `:jest` (zero JUnit!), exercises real OS sockets/files/pipes/processes, and never fakes unsupported capabilities as passing.
4. **Zero Stubs / No Cheating Allowed**: No stubs are allowed—shipping production stubs, `TODO()`, `NotImplementedError`, canned or placeholder fallback returns, silent no-op methods/listeners, or cheating tests (such as `expect(true).toBe(true)` tautologies or silent `return@it` early-exits with zero assertions) is considered cheating, and cheating is strictly forbidden. Every declared API must execute genuine target functionality or throw an explicit typed `KNodeUnsupportedCapabilityException` when the underlying platform strictly lacks the capability.

---

## 3. Module Split, Consumer Opt-In, & Lazy vs. Immediate Loading

1. **Zero Extension Leakage into Core**: `:common`, `:system`, `:jvm`, `:apple`, `:desktop`, `:mobile`, `:web`, `:nodejs`, `:gradle-plugin`, and `:idea-plugin` never import extension classes; wire strictly via `KNodeExtensionRegistry` and `KNodeExtensionContributor`.
2. **Plain JVM Guarantee**: `:jvm` produces a clean headless JAR with zero `java.awt` or `javax.swing` references.
3. **Per-Module Shared Libraries (`knode.dll`, `knode-mod-<mod>.dll`, `knode-ext-<ext>.dll`)**: Consumer builds declare only needed modules/extensions and load them **immediately** on desktop (or embed only enabled classes on JVM/mobile/web). Only NJS's NodeJS mode enables all built-in modules with `lazyLoadModules = true`, loading each module dynamically on `require()`.
4. **Zero-Eager `require` on `:nodejs`**: Accessing `KNode.path` or importing `:modules:path` must never eagerly `require("node:fs")` or `require("node:crypto")`.

---

## 4. Async-First Execution & Concurrency

1. **Promise & Coroutine Parity**: All non-sync I/O returns `KNodePromise<T>` implementing Promises/A+ semantics (`then`, `catchError`, `finallyDo`, `all`, `race`, `any`, `withResolvers`, `.await()`).
2. **Non-Blocking Event Loop**: Keep the 6-phase `KNodeEventLoop` non-blocking; run blocking OS syscalls on bounded `KNodeIoDispatcher` workers (and blocking `:modules:net` socket accept/read/write loops on `netBlockingDispatcher`, backed by `Dispatchers.IO` on JVM/Android/Native and `Dispatchers.Default` on JS/Wasm) and dispatch async callbacks onto the configured loop dispatcher.
3. **Strict Sibling Isolation**: Sibling backends (`mingw`, `linux`, `apple`, `web`, `nodejs`) never cross-import; keep parallel agent scopes disjoint and preserve unrelated docstrings.
