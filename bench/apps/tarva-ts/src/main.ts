import { resolveWorkerCount } from "@tarvajs/runtime";
import { createBenchApp } from "./app.js";

async function main(): Promise<void> {
  const { app } = await createBenchApp();
  const host = app.config.string("HTTP_HOST", "127.0.0.1");
  const port = app.config.int("HTTP_PORT", 8111);
  const rawWorkers = app.config.string("HTTP_WORKERS", "");
  const workers = resolveWorkerCount(rawWorkers || 1);
  const running = await app.serve({ host, port, workers });

  const shutdown = async () => {
    await running.close();
    await app.close();
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

void main();
