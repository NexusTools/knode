# knode — Agent Rules (`AGENTS.md`)

See [`ARCHITECTURE.md`](ARCHITECTURE.md) for module topology (and `docs/core-modules.md` / `docs/jest.md` for human guides).

## Project-Specific Invariants (`com.nexustools.knode`)
- **Encapsulate Native & JS Bindings**: Keep OS peers, C-interop helpers, and JS/Wasm externals non-public (`internal`/`protected`/`private`).
- **1:1 Lazy Delegation**: Map `:nodejs` lazily to native `node:<mod>` built-ins, `:web` to standard Web APIs, and OS targets to genuine Win32/POSIX/Darwin/JDK APIs with zero eager cross-module initialization.
- **Fail-Fast & Capabilities**: Throw typed `KNodeException` subclasses; unsupported platform capabilities must throw `KNodeUnsupportedCapabilityException`.
- **Core/Extension & Headless Boundary**: Core layers and plugins never import extension classes—wire strictly via `KNodeExtensionContributorRegistry` (`KNodeExtensionContributor` SPI). `:jvm` stays headless (`java.awt`/`javax.swing`-free); never cross-import sibling backends.
- **Selective Packaging & Junction Safety**: Consumer builds embed only enabled modules/extensions (`lazyLoadModules = false` default; `true` for NJS NodeJS); native staging and cleanup must preserve POSIX symlinks and Windows directory junctions without traversing them.
- **Async Runtime & Reentrancy**: Keep async I/O `KNodePromise<T>`-based, offload blocking OS/socket I/O to bounded dispatchers, and keep the 6-phase `KNodeEventLoop` reentrant-safe.
- **Unified `knode:jest` Testing & Coverage**: Zero JUnit (`org.junit.*`), `kotlin.test` (`@Test`), legacy Gradle test tasks (`test`, `jvmTest`, `allTests`), or legacy `src/*Test/` directories (enforced by `verifyKNodeJestOnlyTests`). Author `@JestSuite` + `jestSuite(...)` in `src/commonJest/kotlin` (combine cross-platform tests into `commonJest` whenever possible) and `src/<target>Jest/kotlin` (or `src/jest/kotlin` for pure-JVM modules); run `jest(Platform)(Arch)?` and `jestCoverageReport` / `*Merged` (`-PkjestCoverage=true`: JaCoCo `0.8.16`, V8/CDP Web/Node LCOV, optional `-PkjestNativeCoverage=true` LLVM; JUnit XML via `JestJUnitXmlReporter`). Target near-100% genuine line & branch coverage with zero skipped tests (`xit`/`it.skip`/`xdescribe`), zero stubs, and zero tautological assertions.

## Shared Engineering & Toolchain Rules
- **Code Etiquette & Zero-Cheat Mandate**: Export at most 1 public top-level type per `.kt` file named `<TypeName>.kt` (excluding classless DSL files); zero `typealias` shims or duplicate helpers—update call sites directly. Never swallow errors (`runCatching`, empty `catch`, silent no-ops), and ship zero stubs, `TODO()`, canned capability/permission fallbacks, app-name/ID/selector/path fast-paths, or compatibility shims. Keep async I/O non-blocking (`KNodePromise<T>` / `.await()`, `suspend`).
- **Toolchain & Hygiene**: Gradle `9.9.3`, Kotlin `2.5.0`, AGP `9.5.3`, Android SDK `37`, JDK 21+ (never hardcode machine-specific `JAVA_HOME` in docs). Run Gradle strictly sequentially (`--no-daemon --max-workers=2`) to avoid lock/memory contention. Never make assumptions on ambiguous requirements—ask the user.
