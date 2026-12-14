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

Use `ProcessFake` (`Processes.fake()` in Java) to stub command outputs by prefix and assert invoked arguments without spawning real OS processes.
