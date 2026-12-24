import { writeFileSync } from "node:fs";
import {
  Application,
  Env,
  TarvaResponse,
  getHttpWorkerInfo,
  shouldRunBackgroundWorkers,
  splitPoolSize,
} from "@tarvajs/core";
import { defaultServer } from "@tarvajs/runtime";

async function main(): Promise<void> {
  const info = getHttpWorkerInfo();
  const host = process.env["HTTP_HOST"] ?? "127.0.0.1";
  const port = Number.parseInt(process.env["HTTP_PORT"] ?? "0", 10);
  const workers = process.env["HTTP_WORKERS"] ?? "2";
  const markerFile = process.env["TARVA_QUEUE_MARKER_FILE"];

  let engineName = "unknown";
  let queueSkippedInWorker = false;

  const app = Application.configure(Env.of({ APP_ENV: "testing" }))
    .withServer(defaultServer())
    .withRouting((r) => {
      r.get("/worker", () =>
        TarvaResponse.json({
          workerId: info.workerId,
          workerCount: info.workerCount,
          role: info.role,
          pid: process.pid,
          engine: engineName,
          splitPool16: splitPoolSize(16, info.workerCount),
          shouldRunBg: shouldRunBackgroundWorkers(),
          queueSkippedInWorker,
        }),
      );
      r.get("/ping/{n}", (req) => TarvaResponse.text(`pong-${req.param("n")}-${info.workerId}`));
    })
    .build();

  const running = await app.serve({ host, port, workers });
  engineName = running.engine;

  const queueHandle = markerFile
    ? await app.queue({
        isolate: "process",
        run: async ({ signal }) => {
          writeFileSync(
            markerFile,
            JSON.stringify({
              pid: process.pid,
              role: getHttpWorkerInfo().role,
              httpWorkersSkipped: running.workers === 0,
            }),
            "utf8",
          );
          await new Promise<void>((resolve) => {
            if (signal.aborted) resolve();
            else signal.addEventListener("abort", () => resolve(), { once: true });
          });
        },
      })
    : await app.queue({
        isolate: "inline",
        poll: async () => false,
        pollIntervalMs: 50,
      });

  queueSkippedInWorker = queueHandle.skipped;

  if (info.isPrimary) {
    process.stdout.write(
      `TARVA_TEST_READY ${JSON.stringify({
        url: running.url,
        port: running.port,
        workers: running.workers,
        engine: running.engine,
        queueActive: queueHandle.active,
        queueSkipped: queueHandle.skipped,
        queuePid: queueHandle.pid ?? null,
      })}\n`,
    );
  }

  const shutdown = async () => {
    await running.close();
    await app.close();
    if (info.isPrimary) {
      process.stdout.write("TARVA_TEST_STOPPED\n");
    }
    process.exit(0);
  };
  process.once("SIGTERM", () => {
    void shutdown();
  });
  process.once("SIGINT", () => {
    void shutdown();
  });
}

void main();
