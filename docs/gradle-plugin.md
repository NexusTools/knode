# Gradle Plugin & Extension SPI (`:gradle-plugin`)

[`:gradle-plugin`](../gradle-plugin) provides `KNodeGradlePlugin` (`com.nexustools.knode`) and `KNodeSettingsPlugin` (`com.nexustools.knode.settings`) targeting Gradle `9.9.3`, Kotlin `2.5.0`, AGP `9.5.3`, and Android SDK `37`, designed with `open` classes and hooks so downstream frameworks (such as GenericUI) can subclass or compose them without duplicating build logic.

---

## 1. Plugins

- **`KNodeSettingsPlugin` (`com.nexustools.knode.settings`)**:
  - Guards nested composite builds (`gradle.parent != null`) via `isCompositeChildBuild(...)` so included `knode` or framework builds never re-synthesize parent wrappers.
  - Synthesizes an optional `.knode/androidApp` Android application companion wrapper when `knode.android.companion.enabled=true` in `gradle.properties`.
- **`KNodeGradlePlugin` (`com.nexustools.knode`)**:
  - Registers the `knode` DSL extension (`KNodeExtension`).
  - Configures KMP targets/binaries via `KNodeMultiplatformConfigurator`.
  - Registers `generateKNodeBootstrap` (`KNodeGeneratedBootstrapTask`), emitting `KNodeGeneratedBootstrap.kt` per enabled target scope.
  - Wires `buildKNodeNativeSharedLibs<Target>` (`KNodeBuildNativeSharedLibsTask`) and `KNodeNativeSharedLinkHook` for desktop Kotlin/Native executables (including `jestRunner` test binaries and native `KJestExecTask` staging).
  - Applies `:jest:gradle-plugin` (`com.nexustools.knode.jest`) directly without reflection, synchronizes `knode.testing` onto `KJestExtension` to register canonical `jest(Platform)(Arch)?` tasks, rewires `check` to `jest` + `verifyKNodeJestOnlyTests`, and disables legacy Gradle/KMP test tasks.

---

## 2. DSL Configuration (`knode { ... }`)

```kotlin
knode {
    app {
        appId = "com.example.app"
        appName = "Example App"
        appVersion = "1.0.0"
        baseName = "exampleApp"
    }
    backends {
        jvm()        // or desktopJvm()
        windows()    // mingwX64 (plus optional windowsArm64 / windowsX32)
        macos()      // macosArm64 (plus optional macosX64)
        linux()      // linuxX64 (plus optional linuxArm64)
        android()
        ios()
        ipados()
        web()        // js { browser() } + wasmJs { browser() }
        nodejs()     // js { nodejs() } + wasmJs { nodejs() }
    }
    modules {
        lazyLoadModules = false // default: immediate load & link of opted-in modules
        fs()
        path()
        http()
        // or modules("fs", "node:crypto"), or all() for NJS NodeJS mode
    }
    extensions {
        binaryCodecs()
        ipc()
        htmlparser()
        websockets(includeServer = true)
        socketIo(includeServer = false)
        ftp(includeServer = false)
        mail(smtp = true, imap = false, pop3 = false)
        mysql()
        webrtc()
        gamepad()
        nulllogger()
        fetchcache()
        aitooling()
        daemon()
        location()
        usb()
        bluetooth()
        webAuthn()
        schema()
    }
    testing {
        enabled = true
        useJestPlugin = true
        taskPrefix = "jest"
        sourceSetTreeName = "jest"
        allowLegacyTestSourceSets = true
        autoAddJestCoreDependency = true
        suppressRawJestTasks = false
        perTestTimeoutMs = 30_000L
        testTimeoutSeconds = 120L
        forbidLegacyJUnit = true
        enforceAntiCheat = true
        coverage = false
        jsCoverage = false
        nativeCoverage = false
    }
    sourceSets {
        commonJest {
            dependencies {
                // Additional test dependencies for src/commonJest/kotlin
            }
        }
    }
}
```

When both `web()` and `nodejs()` are enabled simultaneously, `KNodeBackendsConfig.requiresDualWebAndNodeDisambiguation()` disambiguates JS/Wasm target names to `jsWeb`/`jsNode` and `wasmJsWeb`/`wasmJsNode`.

---

## 3. Native Shared Library Catalog (`KNodeNativeSharedLibraryCatalog`)

`KNodeNativeSharedLibraryCatalog` classifies `.klib` manifests into topological tiers (`TIER_CORE` -> `TIER_DESKTOP` -> `TIER_MODULES` -> `TIER_EXTENSIONS` -> `TIER_TESTING`), orders groups via Kahn's topological sort, injects `@CName` forced-export bridge symbols for dynamic modules, and respects `lazyLoadModules`:

- `lazyLoadModules = false`: Opted-in `knode-mod-*` groups have `linkDirectlyIntoConsumer = true` and are listed in `cached-libraries.txt`.
- `lazyLoadModules = true`: `knode-mod-*` groups have `linkDirectlyIntoConsumer = false`, remain excluded from `cached-libraries.txt`, and are staged beside the binary for runtime `LoadLibraryW` / `dlopen`.

---

## 4. `KNodeExtensionContributor` SPI

First-party (`KNodeBuiltinExtensionsContributor`) and external framework plugins implement `com.nexustools.knode.gradle.spi.KNodeExtensionContributor` (discovered via `ServiceLoader` or `KNodeExtensionContributorRegistry.register(...)`) to contribute:
- `additionalGradleDependencies(...)` & `requiredBuiltinModules(...)`
- `providerInstallerCalls(...)` & `generateSources(...)` during `KNodeGeneratedBootstrapTask`
- `contributeAndroid(...)`, `contributeDesktop(...)`, `contributeNodeJs(...)`, and `configureProject(...)`.
