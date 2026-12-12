# Root `:jest` Multiplatform Testing Framework

knode replaces JUnit and `kotlin.test` across the repository with its native multiplatform Jest implementation under [`:jest:core`](../jest/core), [`:jest:cli`](../jest/cli), and [`:jest:gradle-plugin`](../jest/gradle-plugin) (zero JUnit, zero `kotlin.test`).

---

## 1. Subprojects

- **`:jest:core`**: Multiplatform DSL (`@JestSuite`, `jestSuite`, `describe`, `it` / `test`), assertions, asymmetric matchers, mocks, fake timers, snapshot manager, runner engine (`JestRunnerEngine`), and reporters (`JestConsoleReporter`, `JestJsonReporter`, `JestHtmlReporter`, `JestTeamCityReporter`, `JestJUnitXmlReporter`).
- **`:jest:cli`**: CLI option parser (`KJestCliOptions`, `KJestCliOptionsParser`) and runner entry point (`KJestCliMain`).
- **`:jest:gradle-plugin`** (`com.nexustools.knode.jest`): Included via `pluginManagement` (`knode-jest-gradle-plugin`) and applied directly by `KNodeGradlePlugin`; discovers `@JestSuite` / `jestSuite(...)` declarations (`KJestTestDiscoveryTask`), wires canonical `jest(Platform)(Arch)?` execution tasks (`KJestExecTask`), disables legacy Gradle/KMP/AGP test tasks, and enforces `verifyKNodeJestOnlyTests`.

---

## 2. Writing `@JestSuite` Tests in `commonJest`

Declare suites in `src/commonJest/kotlin` (or target-specific `src/<target>Jest/kotlin`, and `src/jest/kotlin` on single-target JVM modules) using `@JestSuite` and `jestSuite(...)` from `com.nexustools.knode.jest.dsl`. No `kotlin.test` or `org.junit` imports are needed or permitted.

```kotlin
package com.example.service

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("PathUtilities")
val pathUtilitiesSuite = jestSuite("PathUtilities") {
    var base = ""

    beforeEach {
        base = "/var/app"
    }

    describe("join and normalize") {
        it("joins path segments cleanly") {
            expect("$base/config.json").toContain("/var/app")
            expect(listOf("a", "b")).toHaveLength(2)
        }
    }
}
```

### DSL & Lifecycle

- **Suites & Tests**: `@JestSuite`, `jestSuite("name") { ... }`, `describe`, `it` / `test`, `.only` / `.skip` / `.todo`, `.each(...)`, `.concurrent`, `xdescribe` / `fdescribe`, `xit` / `fit`, `xtest` / `ftest`.
- **Lifecycle Hooks**: `beforeAll`, `afterAll`, `beforeEach`, `afterEach`.

`KJestTestDiscoveryTask` scans `*Jest` (and bridged `*Test` when `allowLegacyTestSourceSets = true`) source files at compile time for top-level `jestSuite(...)` properties and `@JestSuite`-annotated properties, functions, objects, or classes, generating `GeneratedKJestMain.kt` for zero-reflection test execution across all backends.

---

## 3. Matchers, Async Assertions, Mocks, & Fake Timers

`expect(actual)` (`Expectation<T>`) supports negation (`.not`), async resolution (`.resolves`, `.rejects`), and asymmetric matchers (`AsymmetricMatchers`):

- **Equality & Truthiness**: `toBe`, `toEqual`, `toStrictEqual`, `toBeNull`, `toBeNotNull`, `toBeDefined`, `toBeUndefined`, `toBeTruthy`, `toBeFalsy`, `toBeNaN`.
- **Numeric & Strings**: `toBeGreaterThan`, `toBeGreaterThanOrEqual`, `toBeLessThan`, `toBeLessThanOrEqual`, `toBeCloseTo`, `toMatch`.
- **Collections & Objects**: `toContain`, `toContainEqual`, `toHaveLength`, `toHaveProperty`, `toMatchObject`, `toBeInstanceOf`.
- **Exceptions & Custom Matchers**: `toThrow` (message, `Regex`, `KClass`, `Throwable`, `AsymmetricMatcher`), `toMatchCustom`.
- **Asymmetric Matchers**: `expect.any`, `expect.anything`, `expect.arrayContaining`, `expect.objectContaining`, `expect.stringContaining`, `expect.stringMatching`, `expect.closeTo` (plus negated variants).
- **Async `.resolves` / `.rejects` (`SuspendExpectation`)**: Awaits `KNodePromise<T>`, Kotlin `Deferred<T>`, async thunks, and `suspend () -> Any?` lambdas.
- **Mocks & Spies (`JestController`)**: `MockFunction0`/`1`/`2`/`N` (`MockFunctionState`), `SpyHandle`, `ModuleMockRegistry`, and `MockCallResult`.
- **Fake Timers (`FakeTimersController`)**: `jest.useFakeTimers()` / `jest.useRealTimers()` install a virtual `KNodeEventLoopHook` and virtual `KNodeEventLoop`, patching `Date`/`performance` globals on JS/Wasm so `advanceTimersByTime` and `runAllTimers` drive `KNodeEventLoop` deterministically.
- **Snapshots (`SnapshotManager`)**: `toMatchSnapshot`, `toMatchInlineSnapshot`, `toThrowErrorMatchingSnapshot`, `toThrowErrorMatchingInlineSnapshot` with `PrettyFormat` and `PlatformSnapshotStorage` (`-u` / `updateSnapshots`).

---

## 4. Canonical `jest(Platform)(Arch)?` Tasks & JUnit XML Output

`KJestGradlePlugin` registers canonical `jest*` tasks solely for backends enabled in `knode { backends { ... } }` (or the Kotlin Multiplatform / JVM project):

| Scope | Leaf Task(s) | Aggregate Task | Notes |
| :--- | :--- | :--- | :--- |
| **All Host Targets** | All host-runnable enabled `jest*` tasks | `jest` | Root & per-module aggregate |
| **Policy Guard** | `verifyKNodeJestOnlyTests` | — | Fails if `*Jest` / `*Test` Kotlin sources import `org.junit` or `kotlin.test.` or trigger anti-cheat checks |
| **Coverage** | `jestCoverageReport`, `jestCoverageReportMerged` | — | JaCoCo `0.8.16` XML/CSV across JVM & Android + V8/CDP LCOV (`lcov.info`) (`-PkjestCoverage=true`); optional LLVM LCOV (`-PkjestNativeCoverage=true`) |
| **JVM** | `jestJvm` (+ `jestDiscoverJvm`) | `jestJvm` | Headless JVM execution |
| **Android (Host)** | `jestAndroid` (+ `jestDiscoverAndroid`) | `jestAndroid` | Host Android JVM execution |
| **Windows** | `jestWindowsX64` (plus `jestWindowsArm64` / `jestWindowsX32` if enabled) | `jestWindows` | Native `kexe` binary with staged `knode*.dll` shared libs |
| **Linux** | `jestLinuxX64`, `jestLinuxArm64` | `jestLinux` | Native Linux binary with staged `.so` shared libs |
| **macOS** | `jestMacosArm64`, `jestMacosX64` | `jestMacos` | Native macOS binary with staged `.dylib` shared libs |
| **iOS** | `jestIosSimulatorArm64`, `jestIosArm64`, `jestIosX64` | `jestIos` | Apple mobile targets |
| **Node.js** | `jestNodeJs`, `jestNodeWasmJs` | `jestNode` | Executes compiled JS / WasmJS test bundle under Node.js |
| **Web (Browser)** | `jestWebJs`, `jestWebWasmJs` | `jestWeb` | Local `HttpServer` + headless Chromium/Chrome/Edge (`CHROME_BIN`/`EDGE_BIN`/`CHROMIUM_BIN`) |

### Legacy Test Task Disabling & `check` Wiring

When `com.nexustools.knode.jest` is active, standard Gradle/KMP/AGP test tasks (`test`, `jvmTest`, `testAndroid`, `testAndroidHostTest`, `testDebugUnitTest`, `testReleaseUnitTest`, `mingwX64Test`, `linuxX64Test`, `linuxArm64Test`, `macosArm64Test`, `macosX64Test`, `ios*Test`, `jsNodeTest`, `jsBrowserTest`, `wasmJsNodeTest`, `wasmJsBrowserTest`, `jsTest`, `wasmJsTest`, `allTests`, etc.) are disabled (`enabled = false`, `group = null`). The Gradle `check` lifecycle task depends directly on `jest` and `verifyKNodeJestOnlyTests`. Legacy `*Test` source sets are only bridged into the `jest` compilation tree when `allowLegacyTestSourceSets = true`; canonical projects place suites in `src/commonJest/kotlin`, `src/<target>Jest/kotlin`, or `src/jest/kotlin`.

### Reporters & JUnit XML Output

`JestRunnerEngine` supports console, JSON, HTML, TeamCity (auto-enabled when `idea.active=true` or `TEAMCITY_VERSION` is set), and standard CI JUnit XML reporting via `JestJUnitXmlReporter`:

- By default (`junitXmlEnabled = true`), every `KJestExecTask` writes standard `<testsuites>`/`<testsuite>`/`<testcase>` JUnit XML reports to:
  - `build/test-results/<taskName>/TEST-results.xml` (`--junitXml`)
  - `build/test-results/<taskName>/TEST-<suite>.xml` (`--junitXmlDir`)
- Control characters prohibited by XML 1.0 are stripped automatically and attributes/stack traces/diffs are XML-escaped.

---

## 5. Gradle DSL (`kjest { ... }`), CLI Flags, & Filtering

### Gradle DSL

```kotlin
kjest {
    enabled.set(true)
    taskPrefix.set("jest")
    sourceSetTreeName.set("jest")
    allowLegacyTestSourceSets.set(true)
    autoAddJestCoreDependency.set(true)
    autoDiscoverSuites.set(true)
    verbose.set(false)
    teamcity.set(false)
    jsonReport.set(false)
    htmlReport.set(false)
    junitXmlEnabled.set(true)
    forbidLegacyJUnit.set(true)
    enforceAntiCheat.set(true)
    runInBand.set(false)
    maxWorkers.set(4)
    timeoutMs.set(5000L)
    taskTimeoutSeconds.set(120L)
    coverage.set(false)
    jsCoverage.set(false)
    nativeCoverage.set(false)
}
```

### Common Gradle Command-Line Flags

Pass filter and reporter flags directly to `./gradlew` using `-Pkjest.*` properties:

```bash
# Filter suites by file/suite regex and test cases by name regex
./gradlew :modules:fs:jestJvm -Pkjest.testPathPattern=KNodeFs -Pkjest.filter="streams"

# Print verbose per-test output, run sequentially, and bail on first failure
./gradlew jestWindowsX64 -Pkjest.verbose=true -Pkjest.runInBand=true -Pkjest.bail=1

# Update snapshots or emit JaCoCo (0.8.16) / V8-CDP LCOV / LLVM Native coverage reports
./gradlew jestJvm -Pkjest.updateSnapshots=true
./gradlew jestJvm jestCoverageReport -PkjestCoverage=true
./gradlew jest jestCoverageReportMerged -PkjestCoverage=true
./gradlew jestWindowsX64 -PkjestNativeCoverage=true
```

Supported Gradle properties mapped by `KJestGradlePlugin` to `KJestCliMain` flags:
- `-Pkjest.filter=<regex>` or `-PtestNamePattern=<regex>` (`-t` / `--testNamePattern`)
- `-Pkjest.testPathPattern=<regex>` (`--testPathPattern`)
- `-Pkjest.updateSnapshot=true` or `-Pkjest.updateSnapshots=true` (`-u` / `--updateSnapshot`)
- `-Pkjest.bail=<n>` (`--bail=<n>`)
- `-Pkjest.verbose=true` (`--verbose`)
- `-Pkjest.json=true` (`--json`)
- `-Pkjest.html=true` (`--html`)
- `-Pkjest.teamcity=true` (`--teamcity`)
- `-Pkjest.runInBand=true` (`--runInBand`)
- `-Pkjest.maxWorkers=<n>` (`--maxWorkers <n>`)
- `-PkjestCoverage=true` (enables JaCoCo `0.8.16` instrumentation + `jestCoverageReport` / `jestCoverageReportMerged`, V8/CDP LCOV under `build/reports/kjest/coverage/<taskName>/lcov.info`, and Kotlin/Native LLVM LCOV)
- `-PkjestJsCoverage=true` (enables V8/CDP LCOV coverage only)
- `-PkjestNativeCoverage=true` (enables Kotlin/Native `llvm-profdata` + `llvm-cov` LCOV coverage only)

Downstream framework plugins (such as GenericUI) can also customize `KJestExecTask` via typed properties (`bootstrapMainClass`, `junitXmlOutputDir`, `junitXmlEnabled`, `extraJvmArgs`, `environmentVariables`) without reflection.
