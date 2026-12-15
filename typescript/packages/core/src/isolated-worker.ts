import { spawn, type ChildProcess } from "node:child_process";
import { Worker } from "node:worker_threads";
import {
  WORKER_ID_ENV,
  WORKER_ROLE_ENV,
  getHttpWorkerInfo,
  resolveSpawnCommand,
  type WorkerRole,
} from "./workers.js";

export type IsolationMode = "thread" | "process" | "inline";

export interface IsolatedThreadContext {
  readonly workerData: unknown;
  readonly signal: AbortSignal;
  postMessage(message: unknown): void;
  onMessage(listener: (message: unknown) => void): void;
}

export interface IsolatedWorkerOptions {
  /** Isolation strategy: dedicated `node:worker_threads` thread (default) or dedicated child process. */
  mode?: "thread" | "process";
  /** Entry module path or URL for the worker thread (or script for process mode). */
  entry?: string | URL;
  /**
   * Self-contained worker function for `mode: "thread"` (runs in an isolated worker thread
   * via `eval: true`; works on Node.js, Bun, and Bun AOT binaries without external files).
   */
  run?: (ctx: IsolatedThreadContext) => void | Promise<void>;
  /** Structured-cloneable data passed into `worker_threads` `workerData`. */
  workerData?: unknown;
  /** Additional environment variables for the worker thread or process. */
  env?: Record<string, string | undefined>;
  /** Custom command `[exe, ...args]` for `mode: "process"`. Defaults to re-launching the current binary/script. */
  command?: readonly string[];
  /** Role tag placed in `TARVA_WORKER_ROLE` (default `"queue"`). */
  role?: WorkerRole;
  /** Graceful shutdown wait before force-terminating (default 5000ms). */
  shutdownTimeoutMs?: number;
  /** Stdio mode for `mode: "process"` (default `"inherit"`). */
  stdio?: "inherit" | "ignore" | "pipe";
  /** Optional listener for messages sent from a worker thread via `postMessage`. */
  onMessage?: (message: unknown) => void;
  /** Optional listener for worker errors. */
  onError?: (error: Error) => void;
  /** Optional listener invoked when the worker exits. */
  onExit?: (code: number) => void;
}

export interface IsolatedWorkerHandle {
  readonly mode: "thread" | "process";
  readonly role: WorkerRole;
  readonly threadId?: number;
  readonly pid?: number;
  postMessage(message: unknown): void;
  close(): Promise<void>;
}

export interface QueueWorkerRunContext {
  readonly signal: AbortSignal;
  readonly workerData: unknown;
  postMessage(message: unknown): void;
}

export interface StartQueueWorkerOptions {
  /**
   * Execution isolation mode:
   * - `"thread"` (or `true`): dedicated `node:worker_threads` isolate with its own event loop & DB connection.
   * - `"process"`: dedicated child OS process with `TARVA_WORKER_ROLE=queue` (AOT single-binary safe).
   * - `"inline"` (or `false`): runs in-process on the current event loop.
   * Defaults to `"thread"` when `entry` is provided, otherwise `"inline"`.
   */
  isolate?: IsolationMode | boolean;
  /** Worker entry module path or URL (used with `isolate: "thread"` or `"process"`). */
  entry?: string | URL;
  /**
   * Worker loop function.
   * - In `"thread"` mode: must be self-contained (no outer lexical closures).
   * - In `"inline"` or `"process"` (inside the queue worker process): runs directly with `AbortSignal`.
   */
  run?: (ctx: QueueWorkerRunContext) => void | Promise<void>;
  /**
   * Simple polling callback (e.g. `() => queue.workOnce("default")`) for inline/queue-process mode.
   * Return `true` if a job was processed (polls again immediately) or `false` to sleep `pollIntervalMs`.
   */
  poll?: () => boolean | Promise<boolean>;
  /** Sleep interval between empty polls in milliseconds (default 100ms). */
  pollIntervalMs?: number;
  /** Structured-cloneable data passed to the worker (e.g. `{ databaseUrl, queues }`). */
  workerData?: unknown;
  /** Extra environment variables for isolated thread/process workers. */
  env?: Record<string, string | undefined>;
  /** Custom command `[exe, ...args]` for `isolate: "process"`. */
  command?: readonly string[];
  /** Graceful shutdown timeout in milliseconds (default 5000ms). */
  shutdownTimeoutMs?: number;
  /** Stdio mode for `isolate: "process"` (default `"inherit"`). */
  stdio?: "inherit" | "ignore" | "pipe";
  /** Optional message listener (for `"thread"` mode). */
  onMessage?: (message: unknown) => void;
  /** Optional error listener. */
  onError?: (error: Error) => void;
  /** Bypass multi-worker HTTP skip guard (default `false`). */
  force?: boolean;
}

export interface QueueWorkerHandle {
  readonly active: boolean;
  readonly skipped: boolean;
  readonly mode: IsolationMode;
  readonly role: WorkerRole;
  readonly threadId?: number;
  readonly pid?: number;
  postMessage(message: unknown): void;
  close(): Promise<void>;
}

const THREAD_RUNNER_BOOTSTRAP = `
"use strict";
const { parentPort, workerData } = require("node:worker_threads");

const ac = new AbortController();
const listeners = [];

parentPort.on("message", (msg) => {
  if (msg && typeof msg === "object" && msg.__tarvaStop === true) {
    ac.abort();
    return;
  }
  for (const fn of listeners) fn(msg);
});

const ctx = {
  workerData: workerData.payload,
  signal: ac.signal,
  postMessage(message) {
    parentPort.postMessage({ __tarvaUserMsg: true, payload: message });
  },
  onMessage(listener) {
    listeners.push(listener);
  },
};

(async () => {
  try {
    const fn = new Function("require", "return (" + workerData.source + ");")(require);
    parentPort.postMessage({ __tarvaReady: true });
    await fn(ctx);
    parentPort.postMessage({ __tarvaDone: true });
    process.exit(0);
  } catch (err) {
    const e = err instanceof Error ? err : new Error(String(err));
    parentPort.postMessage({
      __tarvaError: true,
      name: e.name || "Error",
      message: e.message || String(err),
      stack: e.stack,
    });
    process.exit(1);
  }
})();
`;

function buildWorkerEnv(
  role: WorkerRole,
  extra?: Record<string, string | undefined>,
): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [k, v] of Object.entries(process.env)) {
    if (v !== undefined && k !== WORKER_ID_ENV) {
      out[k] = v;
    }
  }
  if (extra) {
    for (const [k, v] of Object.entries(extra)) {
      if (v === undefined) delete out[k];
      else out[k] = v;
    }
  }
  out[WORKER_ROLE_ENV] = role;
  delete out[WORKER_ID_ENV];
  return out;
}

function isBunRuntime(): boolean {
  return typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
}

function runThreadWorker(options: IsolatedWorkerOptions): Promise<IsolatedWorkerHandle> {
  const role = options.role ?? "queue";
  const shutdownTimeoutMs = Math.max(100, options.shutdownTimeoutMs ?? 5000);
  const workerEnv = buildWorkerEnv(role, options.env);

  if (!options.entry && !options.run) {
    return Promise.reject(
      new Error('runIsolatedWorker(mode: "thread") requires either `entry` or `run`'),
    );
  }

  const isInlineFn = !options.entry && typeof options.run === "function";
  const worker = isInlineFn
    ? new Worker(THREAD_RUNNER_BOOTSTRAP, {
        eval: true,
        workerData: {
          source: options.run!.toString(),
          payload: options.workerData,
        },
        env: workerEnv,
      })
    : new Worker(options.entry!, {
        workerData: options.workerData,
        env: workerEnv,
      });

  let exited = false;
  let closingPromise: Promise<void> | undefined;
  let resolveExit!: () => void;
  const exitPromise = new Promise<void>((r) => {
    resolveExit = r;
  });

  worker.on("exit", (code) => {
    exited = true;
    resolveExit();
    options.onExit?.(code);
  });

  worker.on("error", (err) => {
    options.onError?.(err instanceof Error ? err : new Error(String(err)));
  });

  const readyPromise = isInlineFn
    ? new Promise<void>((resolve, reject) => {
        let settled = false;
        const onMsg = (msg: unknown) => {
          if (msg && typeof msg === "object") {
            const rec = msg as Record<string, unknown>;
            if (rec["__tarvaReady"] === true) {
              if (!settled) {
                settled = true;
                resolve();
              }
              return;
            }
            if (rec["__tarvaDone"] === true) {
              if (!settled) {
                settled = true;
                resolve();
              }
              return;
            }
            if (rec["__tarvaError"] === true) {
              const err = new Error(String(rec["message"] ?? "Isolated worker failed"));
              err.name = String(rec["name"] ?? "Error");
              if (typeof rec["stack"] === "string") err.stack = rec["stack"];
              if (!settled) {
                settled = true;
                reject(err);
              } else {
                options.onError?.(err);
              }
              return;
            }
            if (rec["__tarvaUserMsg"] === true) {
              options.onMessage?.(rec["payload"]);
              return;
            }
          }
          options.onMessage?.(msg);
        };
        worker.on("message", onMsg);
        worker.once("error", (err) => {
          if (!settled) {
            settled = true;
            reject(err);
          }
        });
        worker.once("exit", (code) => {
          if (!settled) {
            settled = true;
            if (code === 0) resolve();
            else reject(new Error(`Isolated thread worker exited with code ${code}`));
          }
        });
      })
    : (() => {
        worker.on("message", (msg) => {
          options.onMessage?.(msg);
        });
        return Promise.resolve();
      })();

  return readyPromise.then(() => ({
    mode: "thread",
    role,
    threadId: worker.threadId,
    postMessage(message: unknown) {
      if (!exited) worker.postMessage(message);
    },
    async close(): Promise<void> {
      if (closingPromise) return closingPromise;
      closingPromise = (async () => {
        if (exited) return;
        try {
          worker.postMessage({ __tarvaStop: true });
        } catch {
          // Worker may already be closing
        }
        const timer = setTimeout(() => {
          if (!exited) {
            void worker.terminate().catch(() => {});
          }
        }, shutdownTimeoutMs);
        timer.unref?.();
        try {
          await exitPromise;
        } finally {
          clearTimeout(timer);
        }
      })();
      return closingPromise;
    },
  }));
}

interface BunSubprocessLike {
  readonly pid: number;
  readonly exited: Promise<number>;
  kill(signal?: string | number): void;
}

async function runProcessWorker(options: IsolatedWorkerOptions): Promise<IsolatedWorkerHandle> {
  const role = options.role ?? "queue";
  const shutdownTimeoutMs = Math.max(100, options.shutdownTimeoutMs ?? 5000);
  const env = buildWorkerEnv(role, options.env);
  const cmd = options.command ?? resolveSpawnCommand();
  if (cmd.length === 0) {
    throw new Error("runIsolatedWorker(mode: \"process\") could not determine command");
  }
  const stdio = options.stdio ?? "inherit";

  if (isBunRuntime()) {
    const bunGlobal = (globalThis as unknown as {
      Bun: {
        spawn(
          cmd: readonly string[],
          opts: {
            env: Record<string, string>;
            stdout: "inherit" | "ignore" | "pipe";
            stderr: "inherit" | "ignore" | "pipe";
          },
        ): BunSubprocessLike;
      };
    }).Bun;

    const proc = bunGlobal.spawn(cmd, {
      env,
      stdout: stdio,
      stderr: stdio,
    });

    let exited = false;
    void proc.exited.then((code) => {
      exited = true;
      options.onExit?.(code);
    });

    let closingPromise: Promise<void> | undefined;
    return {
      mode: "process",
      role,
      pid: proc.pid,
      postMessage() {
        // Process workers communicate via durable backing stores (DB/Redis) or signals
      },
      async close(): Promise<void> {
        if (closingPromise) return closingPromise;
        closingPromise = (async () => {
          if (exited) return;
          try {
            proc.kill("SIGTERM");
          } catch {
            return;
          }
          const timer = setTimeout(() => {
            if (!exited) {
              try {
                proc.kill("SIGKILL");
              } catch {
                // ignore
              }
            }
          }, shutdownTimeoutMs);
          timer.unref?.();
          try {
            await proc.exited;
          } finally {
            clearTimeout(timer);
          }
        })();
        return closingPromise;
      },
    };
  }

  const [exe, ...args] = cmd;
  const child: ChildProcess = spawn(exe!, args, {
    env,
    stdio: stdio === "inherit" ? "inherit" : stdio === "ignore" ? "ignore" : "pipe",
  });

  let exited = false;
  let resolveExit!: () => void;
  const exitPromise = new Promise<void>((r) => {
    resolveExit = r;
  });

  child.once("error", (err) => {
    options.onError?.(err);
  });
  child.once("exit", (code) => {
    exited = true;
    resolveExit();
    options.onExit?.(code ?? 0);
  });

  let closingPromise: Promise<void> | undefined;
  return {
    mode: "process",
    role,
    pid: child.pid,
    postMessage(message: unknown) {
      if (!exited && typeof child.send === "function") {
        child.send(message as Parameters<NonNullable<ChildProcess["send"]>>[0]);
      }
    },
    async close(): Promise<void> {
      if (closingPromise) return closingPromise;
      closingPromise = (async () => {
        if (exited) return;
        try {
          child.kill("SIGTERM");
        } catch {
          return;
        }
        const timer = setTimeout(() => {
          if (!exited) {
            try {
              child.kill("SIGKILL");
            } catch {
              // ignore
            }
          }
        }, shutdownTimeoutMs);
        timer.unref?.();
        try {
          await exitPromise;
        } finally {
          clearTimeout(timer);
        }
      })();
      return closingPromise;
    },
  };
}

/**
 * Launches a dedicated isolated worker in either a `node:worker_threads` thread (separate JS
 * isolate & event loop, zero HTTP p99 interference) or a dedicated child OS process.
 */
export async function runIsolatedWorker(
  options: IsolatedWorkerOptions,
): Promise<IsolatedWorkerHandle> {
  const mode = options.mode ?? "thread";
  if (mode === "process") {
    return runProcessWorker(options);
  }
  return runThreadWorker(options);
}

function normalizeIsolationMode(options: StartQueueWorkerOptions): IsolationMode {
  if (options.isolate === true) return "thread";
  if (options.isolate === false) return "inline";
  if (options.isolate) return options.isolate;
  return options.entry ? "thread" : "inline";
}

function sleepAbortable(ms: number, signal: AbortSignal): Promise<void> {
  if (signal.aborted) return Promise.resolve();
  return new Promise((resolve) => {
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    timer.unref?.();
    signal.addEventListener("abort", onAbort, { once: true });
  });
}

async function startInlineLoop(
  options: StartQueueWorkerOptions,
  role: WorkerRole,
): Promise<QueueWorkerHandle> {
  const ac = new AbortController();
  const pollIntervalMs = Math.max(5, options.pollIntervalMs ?? 100);

  let loopPromise: Promise<void>;
  if (options.run) {
    loopPromise = Promise.resolve(
      options.run({
        signal: ac.signal,
        workerData: options.workerData,
        postMessage: (m) => options.onMessage?.(m),
      }),
    ).catch((err) => {
      options.onError?.(err instanceof Error ? err : new Error(String(err)));
    });
  } else if (options.poll) {
    const poll = options.poll;
    loopPromise = (async () => {
      while (!ac.signal.aborted) {
        try {
          const worked = await poll();
          if (!worked && !ac.signal.aborted) {
            await sleepAbortable(pollIntervalMs, ac.signal);
          }
        } catch (err) {
          options.onError?.(err instanceof Error ? err : new Error(String(err)));
          if (!ac.signal.aborted) {
            await sleepAbortable(pollIntervalMs, ac.signal);
          }
        }
      }
    })();
  } else {
    throw new Error("startQueueWorker requires `run`, `poll`, or `entry`");
  }

  // If this is a dedicated queue OS process, gracefully abort on SIGTERM/SIGINT
  const onSignal = () => {
    ac.abort();
  };
  if (role === "queue") {
    process.once("SIGTERM", onSignal);
    process.once("SIGINT", onSignal);
  }

  let closingPromise: Promise<void> | undefined;
  return {
    active: true,
    skipped: false,
    mode: "inline",
    role,
    postMessage() {},
    async close(): Promise<void> {
      if (closingPromise) return closingPromise;
      closingPromise = (async () => {
        if (role === "queue") {
          process.off("SIGTERM", onSignal);
          process.off("SIGINT", onSignal);
        }
        ac.abort();
        await loopPromise;
      })();
      return closingPromise;
    },
  };
}

/**
 * Starts a Tarva queue consumer with automatic multi-worker HTTP coordination:
 * - Inside HTTP worker processes (`TARVA_HTTP_WORKER_ID >= 1`), skips cleanly so jobs are
 *   never duplicated across all `N` HTTP workers.
 * - Inside a dedicated queue worker process (`TARVA_WORKER_ROLE=queue`), executes the queue
 *   loop directly with graceful `SIGTERM`/`SIGINT` handling.
 * - Inside the primary process, starts ONE consumer either inline, in a dedicated worker thread
 *   (`isolate: "thread"`), or in a dedicated child process (`isolate: "process"`).
 */
export async function startQueueWorker(
  options: StartQueueWorkerOptions,
): Promise<QueueWorkerHandle> {
  const mode = normalizeIsolationMode(options);
  const info = getHttpWorkerInfo();

  // Never duplicate queue workers across N HTTP workers
  if (info.isWorker && !options.force) {
    return {
      active: false,
      skipped: true,
      mode,
      role: info.role,
      postMessage() {},
      close: async () => {},
    };
  }

  // Already running inside the dedicated queue process spawned by primary
  if (info.isQueueWorker) {
    return startInlineLoop(options, "queue");
  }

  if (mode === "inline") {
    return startInlineLoop(options, info.role);
  }

  if (mode === "thread") {
    const handle = await runIsolatedWorker({
      mode: "thread",
      entry: options.entry,
      run: options.run,
      workerData: options.workerData,
      env: options.env,
      role: "queue",
      shutdownTimeoutMs: options.shutdownTimeoutMs,
      onMessage: options.onMessage,
      onError: options.onError,
    });
    return {
      active: true,
      skipped: false,
      mode: "thread",
      role: "queue",
      threadId: handle.threadId,
      postMessage: (m) => handle.postMessage(m),
      close: () => handle.close(),
    };
  }

  // mode === "process"
  const handle = await runIsolatedWorker({
    mode: "process",
    command: options.command,
    env: options.env,
    role: "queue",
    shutdownTimeoutMs: options.shutdownTimeoutMs,
    stdio: options.stdio,
    onError: options.onError,
  });
  return {
    active: true,
    skipped: false,
    mode: "process",
    role: "queue",
    pid: handle.pid,
    postMessage: (m) => handle.postMessage(m),
    close: () => handle.close(),
  };
}
