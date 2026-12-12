# Design: Process Runner (phase 5b)

Reference: Laravel Go (`go.laravel.com/process`, `processtest`) and Laravel Rust (`laravel::process`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; virtual threads for stdout/stderr
pumping and stdin writing; process-tree cleanup on timeout/stop; no `ThreadLocal`; no mocks.

## Package `io.belac.larajava.process` (`larajava-core`)

1. **`ProcessService`** (`ServiceKey<ProcessService> KEY`, auto-booted in `ApplicationBuilder`):
   - Holds optional `volatile @Nullable ProcessFake` slot so tests install per-app fakes via
     `ProcessFake.on(Application)`.
2. **`ProcessRunner`** (immutable fluent template):
   - Options: `dir(Path)`, `timeout(Duration)` (default 60s; `Duration.ZERO` = no limit),
     `forever()`, `idleTimeout(Duration)`, `env(String, String)`, `envs(Map<String, String>)`,
     `unsetEnv(String)`, `withoutInheritingEnv()`, `input(String)` / `input(byte[])`, `quietly()`,
     `onOutput(Consumer<OutputChunk>)`, `ensureSuccessful()`.
   - Execution: `run(String... command)`, `run(List<String>)`, `shell(String script)`,
     `start(String... command)`, `startShell(String script)`.
   - Named `Processes` static facade (`Processes.run(...)`, `Processes.shell(...)`, `Processes.dir(...)`,
     `Processes.timeout(...)`, `Processes.ensureSuccessful()`, etc.).
3. **Output, Results, Running handle & Exceptions:**
   - `OutputKind` (`STDOUT`, `STDERR`), `OutputChunk` (`@ValueBased` record `(OutputKind kind, byte[] bytes)` + `text()`).
   - `ProcessResult` (`@ValueBased` record `(String command, int exitCode, byte[] outputBytes, byte[] errorOutputBytes)`
     with `output()`, `errorOutput()`, `successful()`, `failed()`, `seeInOutput(String)`,
     `seeInErrorOutput(String)`, `ensureSuccessful()`).
   - `RunningProcess` (`pid()`, `isAlive()`, `waitForResult()`, `waitUntil(Duration, Predicate<String>)`,
     `stop(Duration grace)`).
   - `ProcessStartException`, `ProcessFailedException` (`result()`), `ProcessTimeoutException`
     (`result()`, `isIdle()`), `StrayProcessException`.
4. **Testing (`ProcessFake`):**
   - `ProcessFake.on(Application)` installs a fake on that app; default answer is empty exit 0.
   - `respond(String pattern, ProcessAnswer)` (`*` wildcard matching the formatted command line).
   - `ProcessAnswer` (sealed): `FakeProcessResult` (`ProcessFake.result(...)`), `FakeProcessSequence`
     (`ProcessFake.sequence(...)` + `.whenEmpty(...)`), `FakeProcessTimeout` (`ProcessFake.timedOut(...)`),
     `FakeProcessStartError` (`ProcessFake.failedToStart(...)`), `FakeProcessCallback`
     (`ProcessFake.callback(Function<RecordedCommand, ProcessAnswer>)`).
   - `preventStrayProcesses()`.
   - Assertions: `assertRan(String)`, `assertRanTimes(String, int)`, `assertNotRan(String)`,
     `assertRanInOrder(String...)`, `assertNothingRan()`, `assertRanWhere(Predicate<RecordedCommand>)`,
     `ran()`.
