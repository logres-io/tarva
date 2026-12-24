import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { describe, it } from "node:test";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));

/** Runs a console in its own process, where only the command itself keeps the process alive. */
async function runFor(ms: number, command: string): Promise<{ code: number | null; out: string; early: boolean }> {
  const dir = mkdtempSync(path.join(here, ".tmp-process-"));
  try {
    const file = path.join(dir, "console.mjs");
    writeFileSync(
      file,
      `import { ConsoleApplication } from "@tarvajs/console";
import { MemoryQueueDriver, QueueManager, Scheduler } from "@tarvajs/async";
const cli = new ConsoleApplication({ queue: new QueueManager(new MemoryQueueDriver()), scheduler: new Scheduler() });
process.stdout.write("ready\\n");
void cli.run([${JSON.stringify(command)}]).then((code) => process.exit(code));
`,
    );
    const child = spawn(process.execPath, [file], { stdio: ["ignore", "pipe", "pipe"] });
    let out = "";
    let ended = false;
    const exit = new Promise<number | null>((resolve) =>
      child.on("close", (code) => {
        ended = true;
        resolve(code);
      }),
    );
    await new Promise<void>((resolve) => {
      child.stdout.on("data", (chunk) => {
        out += String(chunk);
        if (out.includes("ready")) resolve();
      });
      child.on("close", () => resolve());
    });
    child.stderr.on("data", (chunk) => (out += String(chunk)));
    await new Promise((resolve) => setTimeout(resolve, ms));
    const early = ended;
    child.kill("SIGTERM");
    return { code: await exit, out, early };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

describe("workers in a process of their own", () => {
  it("wait for work until they are told to stop", async () => {
    const [queue, schedule] = await Promise.all([runFor(1000, "queue:work"), runFor(1000, "schedule:work")]);
    for (const result of [queue, schedule]) {
      assert.equal(result.early, false, result.out);
      assert.equal(result.code, 0, result.out);
      assert.match(result.out, /stopped/i);
    }
  });
});
