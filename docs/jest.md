# Root `:jest` Multiplatform Testing Framework

knode replaces JUnit and `kotlin.test` across the repository with its native multiplatform Jest implementation under `:jest:core`, `:jest:cli`, and `:jest:gradle-plugin` (zero JUnit).

---

## 1. Subprojects

- **`:jest:core`**: Multiplatform DSL, assertions, mocks, fake timers, snapshot manager, runner engine, and reporters.
- **`:jest:cli`**: CLI option parser (`KJestCliOptions`, `KJestCliOptionsParser`) and runner entry point (`KJestCliMain`).
- **`:jest:gradle-plugin`** (`com.nexustools.knode.jest`): Included via `pluginManagement` in `settings.gradle.kts`; discovers `jestSuite(...)` declarations and wires per-target `kjest*Test` tasks plus aggregate `kjestTest`.

---

## 2. DSL & Lifecycle

Declare suites in `commonTest` or target test source sets via `JestGlobals`:

- **Suites & Tests**: `jestSuite("name") { ... }`, `describe`, `it` / `test`, `.only` / `.skip` / `.todo`, `.each(...)`, `.concurrent`, `xdescribe` / `fdescribe`, `xit` / `fit`, `xtest` / `ftest`.
- **Lifecycle Hooks**: `beforeAll`, `afterAll`, `beforeEach`, `afterEach`.

---

## 3. Matchers & Async Assertions

`expect(actual)` (`Expectation<T>`) supports negation (`.not`), async resolution (`.resolves`, `.rejects`), and asymmetric matchers (`AsymmetricMatchers`):

- **Equality & Truthiness**: `toBe`, `toEqual`, `toStrictEqual`, `toBeNull`, `toBeNotNull`, `toBeDefined`, `toBeUndefined`, `toBeTruthy`, `toBeFalsy`, `toBeNaN`.
- **Numeric & Strings**: `toBeGreaterThan`, `toBeGreaterThanOrEqual`, `toBeLessThan`, `toBeLessThanOrEqual`, `toBeCloseTo`, `toMatch`.
- **Collections & Objects**: `toContain`, `toContainEqual`, `toHaveLength`, `toHaveProperty`, `toMatchObject`, `toBeInstanceOf`.
- **Exceptions & Custom Matchers**: `toThrow` (message, `Regex`, `KClass`, `Throwable`, `AsymmetricMatcher`), `toMatchCustom`.
- **Asymmetric Matchers**: `expect.any`, `expect.anything`, `expect.arrayContaining`, `expect.objectContaining`, `expect.stringContaining`, `expect.stringMatching`, `expect.closeTo` (plus negated variants).
- **Async `.resolves` / `.rejects` (`SuspendExpectation`)**: Awaits `KNodePromise<T>`, Kotlin `Deferred<T>`, async thunks, and `suspend () -> Any?` lambdas.

---

## 4. Mocks, Fake Timers, Snapshots, & Reporters

- **Mocks & Spies (`JestController`)**: `MockFunction0`/`1`/`2`/`N` (`MockFunctionState`), `SpyHandle`, `ModuleMockRegistry`, and `MockCallResult`.
- **Fake Timers (`FakeTimersController`)**: `jest.useFakeTimers()` / `jest.useRealTimers()` install a virtual `KNodeEventLoopHook` and virtual `KNodeEventLoop`, patching `Date`/`performance` globals on JS/Wasm so `advanceTimersByTime` and `runAllTimers` drive `KNodeEventLoop` deterministically.
- **Snapshots (`SnapshotManager`)**: `toMatchSnapshot`, `toMatchInlineSnapshot`, `toThrowErrorMatchingSnapshot`, `toThrowErrorMatchingInlineSnapshot` with `PrettyFormat` and `PlatformSnapshotStorage` (`-u` / `updateSnapshots`).
- **Reporters**: `JestConsoleReporter`, `JestJsonReporter`, `JestHtmlReporter`, and `JestTeamCityReporter` (auto-enabled when `idea.active=true` or `TEAMCITY_VERSION` is set).

---

## 5. Gradle DSL (`kjest { ... }`) & Enforcement

```kotlin
kjest {
    autoDiscoverSuites.set(true)
    verbose.set(false)
    teamcity.set(false)
    jsonReport.set(false)
    htmlReport.set(false)
    maxWorkers.set(4)
    timeoutMs.set(30_000L)
}
```

Tasks registered by `KJestGradlePlugin`: `kjestJvmTest`, `kjestAndroidHostTest`, `kjestMingwX64Test`, `kjestLinuxX64Test`, `kjestMacosArm64Test`, `kjestJsNodeTest`, `kjestJsBrowserTest`, `kjestWasmJsNodeTest`, `kjestWasmJsBrowserTest`, and `kjestTest`. When `knode.testing.forbidLegacyJUnit = true` (default), `verifyKNodeJestOnlyTests` fails the build if `org.junit` or `kotlin.test` imports appear in Jest-configured test sources.
