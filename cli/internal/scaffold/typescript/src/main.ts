import { createApp } from "./app.ts";

async function main(): Promise<void> {
  const app = await createApp();
  const host = app.config.string("HTTP_HOST", "127.0.0.1");
  const port = app.config.int("HTTP_PORT", 8000);
  const running = await app.serve({ host, port });
  app.logger.info("Tarva TypeScript listening", {
    url: running.url,
    engine: running.engine,
  });

  const shutdown = async () => {
    await running.close();
    await app.close();
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

void main();
