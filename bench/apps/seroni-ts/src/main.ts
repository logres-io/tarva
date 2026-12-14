import { createBenchApp } from "./app.js";

async function main(): Promise<void> {
  const { app } = await createBenchApp();
  const host = app.config.string("HTTP_HOST", "127.0.0.1");
  const port = app.config.int("HTTP_PORT", 8111);
  const running = await app.serve({ host, port });

  const shutdown = async () => {
    await running.close();
    await app.close();
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

void main();
