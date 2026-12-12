# Core Modules, Event Loop, & Runtime Mappings

knode provides 35 modular Node.js built-in libraries under `:modules:*`, backed by a shared asynchronous core in [`:common`](../common), OS engines in [`:system`](../system), and 1:1 platform adapters.

---

## 1. `KNodePromise<T>`

`com.nexustools.knode.promise.KNodePromise<T>` is knode's Promises/A+ async value container bound to [`KNodeEventLoop`](../common/src/commonMain/kotlin/com/nexustools/knode/loop/KNodeEventLoop.kt) and Kotlin coroutines:

- **Chaining**: `.then(...)`, `.thenCompose(...)`, `.catchError(...)`, `.catchCompose(...)`, `.finallyDo(...)`
- **Combinators & Helpers**: `KNodePromise.resolve(...)`, `reject(...)`, `withResolvers()`, `all(...)`, `allSettled(...)`, `race(...)`, `any(...)`, `async(scope) { ... }`
- **Coroutine Interop**: `suspend fun await(): T` bridges directly into `suspend` functions and `:jest` async assertions.
- **Rejection Tracking**: `addUnhandledRejectionListener` / `addRejectionHandledListener` schedule microtask checks when rejections lack handlers.

---

## 2. Six-Phase `KNodeEventLoop`

`KNodeEventLoop` mirrors libuv's six-phase tick cycle (`KNodeEventLoopPhase`), draining `nextTick` callbacks and Promise microtasks between every callback and phase. While parked on `asyncWakeChannel` inside `runAsync()`, `KNodeEventLoop` releases its foreground lock (`RunnerState.FOREGROUND` -> `IDLE`) and wakes handoff waiters so concurrent or reentrant `runOnce()` calls never deadlock:

1. `TIMERS` — Executes due `setTimeout` / `setInterval` entries (`ref()`, `unref()`, `refresh()`, `cancel()`).
2. `PENDING_CALLBACKS` — Runs deferred I/O and system callbacks.
3. `IDLE_PREPARE` — Internal loop preparation callbacks.
4. `POLL` — Dispatches queued poll callbacks and active poll watchers; computes sleep/wait timeout from earliest `ref` timer.
5. `CHECK` — Executes `setImmediate` callbacks (`KNodeImmediateHandle`).
6. `CLOSE_CALLBACKS` — Executes resource teardown callbacks (`enqueueCloseCallback`), followed by `beforeExit` / `exit` lifecycle events when no keep-alive handles remain.

### `netBlockingDispatcher` in `:modules:net` & Cross-Platform `:modules:crypto`

- **Socket Dispatcher Isolation (`:modules:net`)**: Blocking TCP accept/read/write loops execute on `netBlockingDispatcher` rather than `Dispatchers.Default`:
  - **JVM, Android, & Kotlin/Native** (`jvmAndAndroidMain`, `nativeMain`): `Dispatchers.IO`
  - **JS & Wasm** (`jsAndWasmMain`): `Dispatchers.Default`
  This keeps concurrent socket loops from exhausting `Dispatchers.Default` worker threads while preserving non-blocking loop callback delivery.
- **Cross-Platform Crypto (`:modules:crypto`)**: `KNodeCrypto` delegates to `WebCrypto` (`crypto.subtle` with pure-Kotlin SHA-1/256/384/512 fallback on `:web`), OpenSSL EVP on Linux (`rsa`, `ec`, `ed25519`), Apple Security/CommonCrypto (`rsa`, `ec`), JCA on JVM/Android (`rsa`, `ec`, `ed25519`), and Win32 CNG (`BCrypt*`) paired with pure-Kotlin RFC 8032 `Ed25519Codec` (CNG SHA-512 backed) on Windows.

---

## 3. All 35 Built-In `:modules:*` Subprojects

Access modules via `KNode.require("node:<name>")`, `KNode.getBuiltinModule("node:<name>")`, or typed properties on `KNode` (`KNode.fs`, `KNode.http`, `KNode.crypto`, etc.). Each property reads a `KNodeLazyModuleSlot<T>`.

| Module | Subproject | Shared Lib Stem | Canonical Specifier |
| :--- | :--- | :--- | :--- |
| `fs` | `:modules:fs` | `knode-mod-fs` | `node:fs` |
| `path` | `:modules:path` | `knode-mod-path` | `node:path` |
| `os` | `:modules:os` | `knode-mod-os` | `node:os` |
| `stream` | `:modules:stream` | `knode-mod-stream` | `node:stream` |
| `net` | `:modules:net` | `knode-mod-net` | `node:net` |
| `tls` | `:modules:tls` | `knode-mod-tls` | `node:tls` |
| `dgram` | `:modules:dgram` | `knode-mod-dgram` | `node:dgram` |
| `dns` | `:modules:dns` | `knode-mod-dns` | `node:dns` |
| `http` | `:modules:http` | `knode-mod-http` | `node:http` |
| `https` | `:modules:https` | `knode-mod-https` | `node:https` |
| `http2` | `:modules:http2` | `knode-mod-http2` | `node:http2` |
| `crypto` | `:modules:crypto` | `knode-mod-crypto` | `node:crypto` |
| `zlib` | `:modules:zlib` | `knode-mod-zlib` | `node:zlib` |
| `url` | `:modules:url` | `knode-mod-url` | `node:url` |
| `querystring` | `:modules:querystring` | `knode-mod-querystring` | `node:querystring` |
| `punycode` | `:modules:punycode` | `knode-mod-punycode` | `node:punycode` |
| `util` | `:modules:util` | `knode-mod-util` | `node:util` |
| `string_decoder` | `:modules:string-decoder` | `knode-mod-string-decoder` | `node:string_decoder` |
| `assert` | `:modules:assert` | `knode-mod-assert` | `node:assert` |
| `timers` | `:modules:timers` | `knode-mod-timers` | `node:timers` |
| `console` | `:modules:console` | `knode-mod-console` | `node:console` |
| `tty` | `:modules:tty` | `knode-mod-tty` | `node:tty` |
| `child_process` | `:modules:child-process` | `knode-mod-child-process` | `node:child_process` |
| `worker_threads` | `:modules:worker-threads` | `knode-mod-worker-threads` | `node:worker_threads` |
| `cluster` | `:modules:cluster` | `knode-mod-cluster` | `node:cluster` |
| `readline` | `:modules:readline` | `knode-mod-readline` | `node:readline` |
| `perf_hooks` | `:modules:perf-hooks` | `knode-mod-perf-hooks` | `node:perf_hooks` |
| `async_hooks` | `:modules:async-hooks` | `knode-mod-async-hooks` | `node:async_hooks` |
| `diagnostics_channel` | `:modules:diagnostics-channel` | `knode-mod-diagnostics-channel` | `node:diagnostics_channel` |
| `vm` | `:modules:vm` | `knode-mod-vm` | `node:vm` |
| `v8` | `:modules:v8` | `knode-mod-v8` | `node:v8` |
| `inspector` | `:modules:inspector` | `knode-mod-inspector` | `node:inspector` |
| `module` | `:modules:module` | `knode-mod-module` | `node:module` |
| `fetch` | `:modules:fetch` | `knode-mod-fetch` | `node:fetch` |
| `webstreams` | `:modules:webstreams` | `knode-mod-webstreams` | `node:stream/web` |

Core facilities (`KNodeBuffer`, `KNodeEventEmitter`, `KNodeProcess`) live in `:common`.

---

## 4. 1:1 `:web` & `:nodejs` Runtime Mappings

- **`:web` (`js { browser() }`, `wasmJs { browser() }`)**: `KNodeWebRuntime` registers 1:1 browser API adapters (`fetch`, `URL`, `ReadableStream`/`WritableStream`/`TransformStream`, `crypto.subtle`, OPFS/FSA, `WebSocket`, `CompressionStream`/`DecompressionStream`, `WebWorker`, `performance`). OS-only modules (`net`, `tls`, `dgram`, `dns`, `http2`, `tty`, `child_process`, `cluster`, `readline`, `vm`, `v8`, `inspector`, `module`) fail fast via `WebUnsupportedCapabilityModules` (`KNodeUnsupportedCapabilityException`).
- **`:nodejs` (`js { nodejs() }`, `wasmJs { nodejs() }`)**: `KNodeNodeJsRuntime` registers lazy factories for all 35 modules via `NodeJsModuleBridge` (`@JsFun` WasmJs-safe). `install()` never eagerly calls `require("node:*")`; each module calls `process.getBuiltinModule("node:<mod>")` / `require("node:<mod>")` only when that module's slot is first accessed.

See also [**`lazy-shared-libraries.md`**](lazy-shared-libraries.md) and [**`gradle-plugin.md`**](gradle-plugin.md).
