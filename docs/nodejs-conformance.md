# Upstream Node.js Conformance Suite (`:conformance:nodejs-suite`)

[`:conformance:nodejs-suite`](../conformance/nodejs-suite) discovers and executes upstream Node.js self-test scripts from `extern/node/test` directly against the NJS + `knode` launcher through unified `knode:jest` (`jestJvm`).

---

## 1. Anti-Cheating Launcher Enforcement

`NodeSuiteConfig` strictly verifies `njsNodeExecutable`:

- `validateNotHostNode(candidate)` rejects any executable named `node` or `node.exe`.
- Tests must execute against the NJS `:app` launcher/binary or standalone JAR (`com.nexustools.njs.NodeJS`), never host Node.js.
- `NodeOfficialTestSuiteRunner` clears `NODE_OPTIONS=""` and removes `NODE_PATH` and `NODE_REPL_EXTERNAL_MODULE` from child environments.

---

## 2. Three-Tier Suite Discovery (`NodeTestDiscovery`)

`NodeTestDiscovery` scans all 21 executable directories (3,915 scripts) under `extern/node/test` with zero silent drops:

| Tier | Upstream Directories | Execution Behavior |
| :--- | :--- | :--- |
| **`TIER_1_CORE`** | `parallel`, `sequential`, `es-module`, `async-hooks`, `message`, `wpt`, `report`, `abort`, `pseudo-tty`, `wasi`, `known_issues` | Executed (`parallel`/`es-module`/`async-hooks`/`message`/`pseudo-tty`/`report`/`wasi` run concurrently; `sequential` and serial suites run 1-at-a-time) |
| **`TIER_2_AUXILIARY`** | `pummel`, `internet`, `benchmark`, `doctool` | Executed when `-Pknode.nodejs.tier=all` |
| **`TIER_3_ABI_EXTERNAL`** | `addons`, `node-api`, `js-native-api`, `tick-processor`, `v8-updates`, `embedding` | Classified explicitly as `NodeTestOutcomeKind.ABI_EXTERNAL` (native C++/V8/N-API ABI suites) |

Additional `tools/test.py` mechanics replicated by `NodeOfficialTestSuiteRunner`:
- Parses upstream `// Flags: ...` headers and `.status` expectation files (`NodeTestStatusParser`).
- Assigns unique `TEST_SERIAL_ID`, `TEST_THREAD_ID`, and isolated `NODE_TEST_DIR` per test.
- Enforces per-test process-tree watchdogs (`60s` normal, `240s` `SLOW`).
- Verifies `.out` / `.in` golden output for `message/` and `pseudo-tty/` (`MessageTestVerifier`).
- Records honest `UPSTREAM_PLATFORM_SKIP` only when upstream `.status` / `testcfg.py` or TAP `# SKIP` marks a test skipped for the host OS/arch.

---

## 3. Running Conformance Suites via `jestJvm`

`:conformance:nodejs-suite` runs `NodeOfficialSuiteJestSpec` (`@JestSuite("NodeOfficialTestSuite")`) via `jestJvm`. The `syncNodejsSuiteConfig` task forwards Gradle properties into `build/nodejs-conformance-config.properties`:

```bash
# Default sample mode (validates discovery/parsers + 5-test smoke sample when NJS launcher is present)
./gradlew :conformance:nodejs-suite:jestJvm

# Run Tier 1 core conformance suites against NJS
./gradlew :conformance:nodejs-suite:jestJvm \
  -Pknode.nodejs.tier=tier1 \
  -Pknode.njs.executable=/path/to/njs-node \
  -Pknode.nodejs.testRoot=/path/to/extern/node/test

# Run Tier 1 + Tier 2 and classify Tier 3 ABI_EXTERNAL
./gradlew :conformance:nodejs-suite:jestJvm \
  -Pknode.nodejs.tier=all \
  -Pknode.njs.executable=/path/to/njs-node \
  -Pknode.nodejs.testRoot=/path/to/extern/node/test
```

Supported Gradle properties:
- `knode.nodejs.tier` (`sample` default, `tier1`, or `all`)
- `knode.njs.executable` (path to NJS launcher script, binary, or standalone JAR)
- `knode.nodejs.testRoot` (path to `extern/node/test`)
- `knode.nodejs.workers`
- `knode.nodejs.baseline` (baseline JSON for `NodeTestManifestReporter.checkRegressionRatchet`)

Reports are written to `conformance/nodejs-suite/build/reports/nodejs-conformance/manifest.json`, and JUnit XML results are written to `conformance/nodejs-suite/build/test-results/jestJvm/`.
