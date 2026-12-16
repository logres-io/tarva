---
title: Processes
lead: Spawn external OS commands safely with argument arrays (preventing shell injection), timeouts, environment isolation, streaming stdout/stderr, async handles, and ProcessFake for tests.
---

## Running External Commands

Both Tarva Java (`Processes` / `ProcessRunner`) and Tarva TypeScript (`ProcessRunner` in `@tarva/async`) spawn external commands using explicit argument arrays rather than interpolating strings into a shell — preventing shell-injection vulnerabilities by default.

:::tabs
```java Java 27
import dev.tarva.process.ProcessResult;
import dev.tarva.process.Processes;

ProcessResult res = Processes.run("git", "rev-parse", "--short", "HEAD");
if (res.successful()) {
    String sha = res.output().trim();
}

// Or throw ProcessFailedException automatically on non-zero exit:
ProcessResult strict = Processes.ensureSuccessful()
    .run("ffmpeg", "-i", inputPath, "-f", "mp4", outputPath);

// Inspect stdout, stderr, and exit code:
boolean ok = res.successful();            // exitCode == 0
boolean failed = res.failed();            // exitCode != 0
int code = res.exitCode();
String stdout = res.output();
String stderr = res.errorOutput();
boolean found = res.seeInOutput("main");
boolean hasWarn = res.seeInErrorOutput("warning");
```
```ts TypeScript
import { ProcessRunner } from "@tarva/async";

const runner = new ProcessRunner();

// Pass command + args array (+ optional cwd) — never spawns a shell:
const res = await runner.run("git", ["rev-parse", "--short", "HEAD"]);
if (res.exitCode === 0) {
  const sha = res.stdout.trim();
} else {
  console.error("git failed:", res.stderr);
}

// Run inside a specific working directory:
const status = await runner.run("git", ["status", "--short"], "/srv/repos/app");
```
:::

## Fluent Configuration: Timeouts, Environment, Working Directory & Stdin (Java)

Every configuration method on Java's `ProcessRunner` returns a new immutable instance, making preconfigured runners safe to share across virtual threads. By default, processes inherit the parent environment and enforce a **60-second** total timeout.

```java Java 27
import dev.tarva.process.OutputKind;
import dev.tarva.process.ProcessResult;
import dev.tarva.process.ProcessRunner;
import dev.tarva.process.Processes;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

// Working directory, timeouts, environment control, and stdin piping:
ProcessRunner pdfTool = Processes.dir(Path.of("/srv/workdir"))
    .timeout(Duration.ofSeconds(30))        // total wall-clock timeout (or .forever() to disable)
    .idleTimeout(Duration.ofSeconds(10))    // kill if no stdout/stderr activity for 10s
    .env("LC_ALL", "C.UTF-8")
    .envs(Map.of("TMPDIR", "/tmp/pdf", "LOG_LEVEL", "warn"))
    .unsetEnv("AWS_SECRET_ACCESS_KEY")      // strip sensitive inherited vars
    .ensureSuccessful();

// Or start from a completely clean environment:
ProcessResult isolated = Processes.withoutInheritingEnv()
    .env("PATH", "/usr/bin:/bin")
    .input("{\"hello\":\"world\"}\n")
    .run("jq", "-r", ".hello");

// Explicit shell invocation when pipelines or shell globbing are intentionally needed:
ProcessResult piped = Processes.timeout(Duration.ofSeconds(15))
    .shell("ls -la | wc -l");

// Suppress buffering output in memory for noisy commands:
ProcessResult quiet = Processes.quietly().run("tar", "-czf", "backup.tar.gz", "data");
```

On timeout, Java destroys the entire descendant process tree and throws `ProcessTimeoutException` (which carries the partial `ProcessResult` captured so far and whether it was an idle timeout). If the executable cannot be started, `ProcessStartException` is thrown.

## Streaming Output & Concurrent Asynchronous Processes

### Live Output Callbacks & `RunningProcess` (Java)

Use `.onOutput(...)` to stream stdout/stderr chunks as they arrive, and `.start(...)` / `.startShell(...)` to launch a `RunningProcess` asynchronously. `RunningProcess` pumps stdout and stderr concurrently on virtual threads so OS pipe buffers never deadlock, and lets you await readiness lines (`waitUntil`), stop gracefully with `SIGTERM` + fallback `SIGKILL` (`stop`), or run multiple commands concurrently.

```java Java 27
import dev.tarva.process.OutputKind;
import dev.tarva.process.ProcessResult;
import dev.tarva.process.Processes;
import dev.tarva.process.RunningProcess;
import java.time.Duration;

// Stream output live while running:
Processes.onOutput(chunk -> {
    if (chunk.kind() == OutputKind.STDERR) {
        log.warn("[build] {}", chunk.text());
    } else {
        log.info("[build] {}", chunk.text());
    }
}).ensureSuccessful().run("make", "build");

// Start a background daemon, wait for readiness, then stop gracefully:
RunningProcess server = Processes.forever().start("redis-server", "--port", "6399");
boolean ready = server.waitUntil(Duration.ofSeconds(5), line -> line.contains("Ready to accept"));
long pid = server.pid();
boolean alive = server.isAlive();
ProcessResult stopped = server.stop(Duration.ofSeconds(3));

// Run multiple independent commands concurrently:
RunningProcess lint = Processes.start("npm", "run", "lint");
RunningProcess types = Processes.start("npm", "run", "typecheck");
ProcessResult lintRes = lint.waitForResult();
ProcessResult typesRes = types.waitForResult();
```

### Concurrent Commands (TypeScript)

In TypeScript, launch independent commands in parallel with `Promise.all`:

```ts TypeScript
const [lint, types] = await Promise.all([
  runner.run("npm", ["run", "lint"]),
  runner.run("npm", ["run", "typecheck"]),
]);
```

## Faking Processes in Tests (`ProcessFake`)

Avoid spawning slow or brittle OS commands in tests with `ProcessFake`.

- **Java 27**: `ProcessFake.on(app)` intercepts all `Processes.*` calls for that `Application` instance. Stub wildcard command patterns (`*`) with `result`, `timedOut`, `idleTimedOut`, `failedToStart`, `sequence`, or `callback`, block unexpected commands with `preventStrayProcesses()`, and assert invocations with `assertRan`, `assertRanTimes`, `assertNotRan`, `assertRanInOrder`, `assertRanWhere`, and `assertNothingRan`. Call `ProcessFake.reset(app)` during teardown if reusing an `Application`.
- **TypeScript**: Inject `ProcessFake` wherever a `ProcessRunner` is accepted, stub command prefixes with `.stub(prefix, { exitCode, stdout, stderr })`, and inspect `fake.ran`.

:::tabs
```java Java 27
import dev.tarva.process.ProcessFake;
import dev.tarva.process.ProcessResult;
import dev.tarva.process.Processes;

ProcessFake fake = ProcessFake.on(app)
    .preventStrayProcesses()
    .respond("git rev-parse*", ProcessFake.result("a1b2c3d\n"))
    .respond("ffmpeg*", ProcessFake.sequence(
        ProcessFake.result(1, "", "temporary codec error"),
        ProcessFake.result(0, "encoded ok\n", "")
    ))
    .respond("slow-tool*", ProcessFake.timedOut(ProcessFake.result("partial output")))
    .respond("missing-bin*", ProcessFake.failedToStart("No such file or directory"))
    .respond("echo*", ProcessFake.callback(cmd ->
        ProcessFake.result("echoed: " + String.join(" ", cmd.args()))
    ));

ProcessResult sha = Processes.run("git", "rev-parse", "--short", "HEAD");
assertThat(sha.output().trim()).isEqualTo("a1b2c3d");

fake.assertRan("git rev-parse --short HEAD")
    .assertRanTimes("git rev-parse --short HEAD", 1)
    .assertNotRan("rm -rf /")
    .assertRanWhere(cmd -> "git".equals(cmd.program()) && cmd.args().contains("HEAD"));
```
```ts TypeScript
import { ProcessFake } from "@tarva/async";

const fake = new ProcessFake()
  .stub("git rev-parse", { stdout: "a1b2c3d\n" })
  .stub("ffmpeg", { exitCode: 1, stderr: "invalid input" });

const sha = await fake.run("git", ["rev-parse", "--short", "HEAD"]);
expect(sha.exitCode).toBe(0);
expect(sha.stdout.trim()).toBe("a1b2c3d");

expect(fake.ran).toEqual([
  { command: "git", args: ["rev-parse", "--short", "HEAD"] },
]);
```
:::
