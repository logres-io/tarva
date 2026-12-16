---
title: Processes
lead: Spawn external commands safely with argument arrays (no shell injection), captured output, and ProcessFake for tests.
---

## Running External Commands

:::tabs
```java Java 27
ProcessResult res = Processes.run("git", "rev-parse", "--short", "HEAD");
if (res.successful()) {
    String sha = res.output().trim();
}
```
```ts TypeScript
const runner = new ProcessRunner();
const res = await runner.run("git", ["rev-parse", "--short", "HEAD"]);
if (res.exitCode === 0) {
  const sha = res.stdout.trim();
}
```
:::

## Faking Processes in Tests

Use `ProcessFake` (`ProcessFake.on(app)` in Java, `new ProcessFake()` in TypeScript) to stub command outputs by pattern/prefix and assert invoked commands without spawning real OS processes:

:::tabs
```java Java 27
var fake = ProcessFake.on(app)
    .preventStrayProcesses()
    .respond("git rev-parse*", ProcessFake.result("a1b2c3d\n"));

ProcessResult res = Processes.run("git", "rev-parse", "--short", "HEAD");
fake.assertRan("git rev-parse --short HEAD");
```
```ts TypeScript
const fake = new ProcessFake()
  .stub("git rev-parse", { stdout: "a1b2c3d\n" });

const res = await fake.run("git", ["rev-parse", "--short", "HEAD"]);
```
:::
