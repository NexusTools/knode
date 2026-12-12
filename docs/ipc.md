# Inter-Process Communication (`:extensions:ipc`)

`:extensions:ipc` provides cross-platform typed binary IPC, OS transport drivers, descriptor/handle passing, and lock-free shared-memory ring buffers.

> **Migration Note**: GenericUI's legacy `:extensions:ipc` module has been migrated into `knode` as `:extensions:ipc` (`com.nexustools.knode.ipc`). Consumers should enable `extensions { ipc() }` in `knode { ... }` (or depend on `:extensions:ipc`) rather than referencing the old GenericUI IPC module.

---

## 1. Platform Transports

`IpcChannelAddress.resolveDesktopEndpoint(channelName, runtimeDir, osHint, namespacePrefix)` hashes the current user scope and channel path into deterministic endpoints:

| Target | Transport | Security & Implementation |
| :--- | :--- | :--- |
| **Windows (`mingwX64`)** | Win32 Named Pipes (`\\.\pipe\...`) | `WindowsNamedPipeConnection` + `WindowsNamedPipeSecurity` builds a current-user SID DACL (`SECURITY_ATTRIBUTES` with `InitializeSecurityDescriptor` / `AddAccessAllowedAce`) |
| **Linux (`linuxX64`, `linuxArm64`)** | `AF_UNIX` `SOCK_STREAM` | `LinuxUnixSocketConnection` + `LinuxUnixSocketAddressHelper`: `0700` parent dir, `0600` socket file, stale socket recovery, and `SO_PEERCRED` verification (`pid > 0 && uid == geteuid()`) |
| **macOS (`macosArm64`, `macosX64`)** | `AF_UNIX` & macOS XPC (`libxpc`) | `MacosUnixSocketConnection` (`AF_UNIX`) and `MacosXpcConnection` / `MacosXpcListenerSupport` / `XpcListenerHandle` (`xpc_connection_t`, `NSCondition` inbox) |
| **JVM (`jvm`)** | Win32 Named Pipes (JDK 22+ FFM) & `AF_UNIX` (JDK 16+ JEP 380) | `JvmWindowsNamedPipeBridge` uses reflection over `java.lang.foreign` (`kernel32.dll` + `advapi32.dll` user-SID DACL) while compiling cleanly under JDK 11; `JvmUnixDomainSocketBridge` reflects JEP 380 `UnixDomainSocketAddress` + POSIX permissions; `JvmFallbackNamedPipeClientConnection` handles pure-file fallback |
| **Android (`android`)** | Android `Binder` | `AndroidServiceIpcBinder`, `AndroidServiceIpcClient`, `AndroidServiceIpcBundleCodec`, `AndroidBinderChunkAssembler` — supports `PING`, `DeathRecipient` callbacks, >240 KB chunked `BinaryJson` transactions, and `KNodePromise` / `suspend` wrappers |
| **Node.js (`:nodejs`)** | Node `net` Pipes / `AF_UNIX` | `NodeJsIpcConnection` layers `[4-byte BE length][BinaryJson body]` framing over `KNodeNetSocket` (`node:net` pipes / domain sockets) |

---

## 2. Descriptor / Handle Passing (`IpcDescriptorHandle`)

`IpcDescriptorHandle` wraps transferable OS handles (`POSIX_FD` or `WIN32_HANDLE`) with `.duplicate()`, `.detach()`, and `.close()`:

- **Linux & macOS**: `LinuxScmRightsHelper` / `MacosScmRightsHelper` transfer file descriptors over `AF_UNIX` using `sendmsg` / `recvmsg` with `SCM_RIGHTS` ancillary data.
- **Windows**: `DuplicateHandle` transfers Win32 handles across processes.

---

## 3. Lock-Free Shared Memory Rings (`IpcSharedMemoryRing`)

`IpcSharedMemoryRing` implements a wait-free single-producer / single-consumer (SPSC) ring buffer over OS-backed `IpcSharedMemoryRegion`:

- **Backends**: `CreateFileMappingW` / `MapViewOfFile` (`WindowsSharedMemoryRegion`), `shm_open` / `memfd_create` / `mmap` (`LinuxSharedMemoryRegion`, `MacosSharedMemoryRegion`), and `JvmSharedMemoryRegion` on JVM.
- **64-Byte Control Header**:
  - `[0..3]`: magic `0x4B53484D` (`"KSHM"`)
  - `[4..7]`: format version (`1`)
  - `[8..11]`: data region byte capacity
  - `[16..23]`: monotonic `writeOffset` (producer-owned)
  - `[32..39]`: monotonic `readOffset` (consumer-owned)
- **Codec**: `IpcExtension.registerProviders()` registers `IpcPacket.CODEC` with `BinaryCodecRegistry` (`:extensions:binarycodecs`).
