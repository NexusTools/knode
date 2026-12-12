# Modular & Lazy Native Shared Libraries

On native desktop targets (`mingwX64`, `linuxX64`, `linuxArm64`, `macosArm64`, `macosX64`), knode splits its runtime into modular dynamic shared libraries via `KNodeNativeSharedLibraryCatalog` and `KNodeBuildNativeSharedLibsTask`.

---

## 1. Shared Library Naming Matrix

| Group | Tier | Windows (`mingw*`) | Linux (`linux*`) | macOS (`macos*`) |
| :--- | :--- | :--- | :--- | :--- |
| Kotlin/Native runtime (`stdlib`, `platform.*`, coroutines) | `TIER_KLIB` (0) | `klib.dll` | `libklib.so` | `libklib.dylib` |
| Core runtime (`:common`, `:system`, `:apple`) | `TIER_CORE` (10) | `knode.dll` | `libknode.so` | `libknode.dylib` |
| Desktop host runtime (`:desktop`) | `TIER_DESKTOP` (20) | `knode-windows.dll` | `libknode-linux.so` | `libknode-macos.dylib` |
| Built-in Node.js modules (`:modules:<mod>`) | `TIER_MODULES` (30) | `knode-mod-<mod>.dll` | `libknode-mod-<mod>.so` | `libknode-mod-<mod>.dylib` |
| First-party extensions (`:extensions:<ext>`) | `TIER_EXTENSIONS` (40) | `knode-ext-<ext>.dll` | `libknode-ext-<ext>.so` | `libknode-ext-<ext>.dylib` |
| Jest testing framework (`:jest:core`, `:jest:cli`) | `TIER_TESTING` (50) | `knode-jest.dll` | `libknode-jest.so` | `libknode-jest.dylib` |

Notes:
- Windows DLLs intentionally omit the `lib` prefix (`klib.dll`, `knode.dll`, `knode-mod-fs.dll`) and pair with `.dll.a` import libraries during linking (`.dll.a` files are excluded when staging runtime binaries).
- `KNodeBuildNativeSharedLibsTask` compiles klibs through Stage A (`dynamic_cache` / `static_cache` for `platform.*`) and Stage B group linking (`clang++` / `ld.lld` / `xcrun ld`), cached under `<gradleUserHome>/caches/knode-native-shared/`. `KNodeWindowsCoffObjectPartitioner` and `KNodeKonanCompilerShim` handle Windows COFF object partitioning and Konan compiler caching.
- `KNodeNativeSharedLinkHook` attaches both native app executables and `jestRunner` (`KJestExecTask`) native test executables, using `KNodeSymlinkPreservingCopy` so POSIX symlinks are preserved and Windows directory junctions are never traversed during staging or cleanup.

---

## 2. Consumer Immediate Loading vs. NJS Lazy Loading

`KNodeModulesConfig.lazyLoadModules` controls whether opted-in modules are linked/registered immediately at startup or loaded dynamically on demand.

### Consumer Apps (`lazyLoadModules = false`, default)

1. Consumer `build.gradle.kts` opts in only to needed modules (e.g., `knode { modules { fs(); path(); http() } }`).
2. `KNodeModulesConfig.directCompileGradlePaths()` includes those `:modules:*` projects (plus transitive module deps when `includeTransitiveModuleDependencies = true`).
3. Only the selected `knode-mod-<mod>` shared libraries are built, directly import-linked, and staged beside the executable.
4. `KNodeGeneratedBootstrap.kt` sets `KNodeModuleRegistry.lazyDynamicLoadingEnabled = false` and emits explicit `KNodeModuleRegistry.registerProvider(...)` calls for each opted-in module at startup.

### NJS NodeJS Mode (`lazyLoadModules = true`)

1. NJS enables `modules.all()` and sets `lazyLoadModules = true`.
2. `KNodeModulesConfig.directCompileGradlePaths()` returns empty so `knode-mod-*` libraries are **not** import-linked into the NJS executable; `KNodeSharedLibraryPlan.linkDirectlyIntoConsumer` is `false` for `TIER_MODULES`, and `cached-libraries.txt` omits them.
3. All 35 `knode-mod-*` shared libraries are built and staged beside the `njs` binary.
4. `KNodeGeneratedBootstrap.kt` sets `KNodeModuleRegistry.lazyDynamicLoadingEnabled = true` and omits static `registerProvider(...)` calls.
5. When JavaScript executes `require("fs")` or `require("node:http")`, `KNode.require(...)` delegates to `KNodeModuleRegistry.getOrLoad(id)`:
   - `KNodeDynamicLibraryLoader.loadModuleSymbol(id.sharedLibStem, id.nativeRegisterSymbol)` invokes `LoadLibraryW` + `GetProcAddress` (Windows) or `dlopen` + `dlsym` (Linux/macOS) for `@CName("knode_mod_<ident>_register")`.
   - `KNodeNativeSharedLibraryCatalog.forcedExportSymbolsForGroup(...)` ensures `@CName` entry points are never dead-stripped during linking.

---

## 3. Non-Desktop Targets

- **JVM, Android, iOS, Web**: Only opted-in `:modules:*` and `:extensions:*` dependencies are compiled into the JAR, APK, framework, or JS/Wasm bundle. On JVM, `KNodeDynamicLibraryLoader.loadProviderClass(providerClassName)` supports `Class.forName` fallback when `lazyDynamicLoadingEnabled = true`.
- **NodeJS (`:nodejs`)**: All 35 wrappers are lightweight slots that never invoke `require("node:*")` until first accessed.

See [**`gradle-plugin.md`**](gradle-plugin.md) for the Gradle configuration API.
