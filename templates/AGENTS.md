# KNode — Consumer Project Agent Guide

Rules for AI agents working in this KNode Kotlin Multiplatform application.

## 1. Architecture & Code Discipline
1. **Single `commonMain` & File Layout**: Keep shared code in `src/commonMain/kotlin/`; add platform source sets only when strictly necessary. Export at most one public top-level type per `.kt` file named `<TypeName>.kt` (excluding classless DSL files).
2. **Selective Modules & Extensions**: Declare only required targets, Node.js built-in modules, and extensions inside `knode { backends { ... }; modules { ... }; extensions { ... } }` (`lazyLoadModules = false` for standalone apps).
3. **Async-First Runtime**: Use `KNodePromise<T>` / `.await()`, `suspend` functions, and KNode streams/dispatchers for non-blocking I/O; never block event loops with synchronous I/O or sleep waits.
4. **Fail Fast & Zero Stubs**: Never swallow errors (`runCatching`, empty `catch`, silent no-ops)—throw typed `KNodeException` subclasses. Never add `typealias`/compatibility shims or ship stubs, `TODO()`s, or canned fallback returns.

## 2. Unified `jest` Testing (`knode:jest` Only)
1. **Zero JUnit, `kotlin.test`, or Legacy `src/*Test/`**: Enforced by `verifyKNodeJestOnlyTests`. Author cross-platform suites in `src/commonJest/kotlin/` and platform-only suites in `src/<target>Jest/kotlin/` (or `src/jest/kotlin/` for pure-JVM modules) using `@JestSuite` and `jestSuite(...)` (`com.nexustools.knode.jest.dsl.*`) with explicit timeouts and real assertions against genuine platform primitives.

## 3. Gradle Commands
- **Run tests**: `./gradlew jest` (all enabled host targets), `./gradlew jestJvm`, `./gradlew jestAndroid`, `./gradlew jestWindowsX64` (`jestWindows`), `./gradlew jestLinuxX64` / `jestLinuxArm64` (`jestLinux`), `./gradlew jestMacosArm64` / `jestMacosX64` (`jestMacos`), `./gradlew jestIosSimulatorArm64` (`jestIos`), `./gradlew jestNodeJs` / `jestNodeWasmJs` (`jestNode`), `./gradlew jestWebJs` / `jestWebWasmJs` (`jestWeb`).
- **Verify & coverage**: `./gradlew verifyKNodeJestOnlyTests`, `./gradlew jestCoverageReport -PkjestCoverage=true` (JUnit XML reports in `build/test-results/<taskName>/`).
