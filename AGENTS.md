# knode — Agent Rules (`AGENTS.md`)

See [`ARCHITECTURE.md`](ARCHITECTURE.md) for module topology (`docs/core-modules.md` and `docs/jest.md` are human guides).

## Project Invariants (`com.nexustools.knode`)
- **Proper Engineering & Zero Hacks**: Always implement proper, professional, root-cause solutions—even when harder or slower. Hacks may never be used as quick fixes for user-reported bugs; every bug must receive a proper, professional root-cause fix after thorough investigation with zero bug-specific hacks. Strictly forbid band-aids, brittle workarounds, shortcuts, private/undocumented OS or JDK reflection, busy-wait spinlocks, sleep/polling timers, CLI shell-outs, raw byte-offset struct hacks, test-runtime detection in production, or synthetic/canned protocol, security, and capability fallbacks.
- **Encapsulate Native & JS Bindings**: Keep OS peers, C-interop helpers, and JS/Wasm externals non-public (`internal`/`protected`/`private`).
- **1:1 Lazy Delegation**: Map `:nodejs` lazily to native `node:*` built-ins, `:web` to standard Web APIs, and OS targets to genuine Win32/POSIX/Darwin/JDK APIs with zero eager cross-module initialization.
- **Fail-Fast & Capabilities**: Throw typed `KNodeException` subclasses; unsupported platform capabilities must throw `KNodeUnsupportedCapabilityException`.
- **Core/Extension & Headless Boundary**: Core layers and plugins never import extensions (wire strictly via `KNodeExtensionContributorRegistry` / `KNodeExtensionContributor` SPI). `:jvm` stays headless (`java.awt`/`javax.swing`-free); never cross-import sibling backends or hardcode downstream consumer logic.
- **Selective Packaging & Link Safety**: Embed only enabled modules/extensions (`lazyLoadModules = false` default; `true` for NJS NodeJS). Native staging and cleanup must preserve POSIX symlinks and Windows directory junctions without traversing them.
- **Async Runtime & Reentrancy**: Keep async I/O `KNodePromise<T>`/`suspend`-based, offload blocking OS/socket I/O to bounded dispatchers, and keep the 6-phase `KNodeEventLoop` reentrant-safe.
- **Unified `knode:jest` Testing**: Zero JUnit, `kotlin.test`, legacy test tasks, or legacy `src/*Test/` directories (enforced by `verifyKNodeJestOnlyTests`). Author `@JestSuite` + `jestSuite(...)` in `src/commonJest/kotlin` (prefer shared cross-platform suites) and `src/<target>Jest/kotlin` (or `src/jest/kotlin` for pure-JVM). Run `jest(Platform)(Arch)?` and `jestCoverageReport`/`*Merged` (`-PkjestCoverage=true`, optional `-PkjestNativeCoverage=true`); target near-100% genuine line/branch coverage with zero skipped tests, stubs, or tautological assertions.

## Shared Engineering & Toolchain Rules
- **Code Etiquette**: Export at most one public top-level type per `.kt` file named `<TypeName>.kt` (excluding classless DSL files); zero `typealias` shims, compatibility shims, stubs, `TODO()`, app/selector/path fast-paths, or duplicate helpers—update call sites directly. Never swallow errors (`runCatching`, empty/broad `catch`, silent no-ops).
- **Toolchain & Clarity**: Gradle `9.9.3`, Kotlin `2.5.0`, AGP `9.5.3`, Android SDK `37`, JDK 21+ (no machine-specific paths in repo docs). Run Gradle sequentially (`--no-daemon --max-workers=2` or workspace limit). Ask the user on ambiguous requirements—never assume.
