# nulllogger

Cross-platform structured logging with color scopes, timers, memory ring buffer, composite backends, and relay observers (ESM v2).

## Installation

```bash
npm install nulllogger
```

## Quick Start (ESM)

```js
import {
  NullLogger,
  LoggerLevel,
  MemoryLoggerBackend,
  CompositeLoggerBackend,
  TextLoggerBackend
} from "nulllogger";

const log = new NullLogger("cyan:HTTP", "Auth");
log.info("Server listening on port", 8080);

// Adjust verbosity dynamically
NullLogger.setMinLevel(LoggerLevel.DEBUGGING);
log.debug("Verbose diagnostics enabled");

// Sync & async timers
log.timer("loadConfig", (child) => {
  child.info("Parsing config");
});

const result = await log.timerAsync("fetchUser", async (child) => {
  child.debug("Querying profile");
  return { id: 1 };
});
```

## Memory Ring Buffer, Composite Backends, and Relays

```js
import {
  NullLogger,
  LoggerLevel,
  MemoryLoggerBackend,
  CompositeLoggerBackend,
  TextLoggerBackend,
  NullLoggerMemoryBuffer
} from "nulllogger";

const memory = new MemoryLoggerBackend(new NullLoggerMemoryBuffer(1000));
NullLogger.active = new CompositeLoggerBackend(memory, new TextLoggerBackend());

const relayBuffer = new NullLoggerMemoryBuffer(500, LoggerLevel.GEARS);
const dispose = NullLogger.addRelay(relayBuffer);

// ...
dispose();
```

## Shared Global State

Configuration, active backend, registered backend factories, and relay observers are anchored on `globalThis[Symbol.for("nexustools.nulllogger.state")]` so independent packages in the same JS runtime automatically share logging settings and relays.

## Environment Variables

- `VERBOSE`: `"gears"`, `"debug"`, `"perf"`, `"timer"`, `"info"`, `"warn"`, `"error"`, `"fatal"`, `"silent"`, or `"0"`..`"7"`.
- `LOGGER_IMPL`: `"ansi"`, `"text"`, `"memory"`, `"silent"`, `"browser-console"`, or a custom registered backend id.
- `NULLLOGGER_NO_COLOR`: disable ANSI color output when non-empty.
- `LOGGER_NO_TIMESTAMP`: omit timestamps in log tags when non-empty.
- `LOGGER_NO_LINEDOWN`: keep tag and log message on a single line when non-empty.
