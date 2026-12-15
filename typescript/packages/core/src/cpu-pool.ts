import { Worker, type Transferable } from "node:worker_threads";
import { Current, ServiceKey } from "./scope.js";
import { detectAvailableCores } from "./workers.js";

export type CpuPoolTransferItem = Transferable;

export interface CpuTaskContext {
  /** Wraps a return value with zero-copy transferable `ArrayBuffer`s to move back to the caller. */
  transfer<T>(value: T, transferList: readonly CpuPoolTransferItem[]): TransferResult<T>;
}

export interface TransferResult<T> {
  readonly __tarvaTransfer: true;
  readonly value: T;
  readonly transfer: readonly CpuPoolTransferItem[];
}

/**
 * Marks a task return value with zero-copy transferable objects (`ArrayBuffer`, `MessagePort`, etc.)
 * to transfer back from the worker thread to the main thread without copying.
 */
export function transferResult<T>(
  value: T,
  transfer: readonly CpuPoolTransferItem[],
): TransferResult<T> {
  return { __tarvaTransfer: true, value, transfer };
}

export type CpuTaskFn<I = unknown, O = unknown> = (
  input: I,
  ctx: CpuTaskContext,
) => O | TransferResult<O> | Promise<O | TransferResult<O>>;

export interface CpuPoolOptions {
  /** Number of worker threads (`"auto"` or integer >= 1). Defaults to `"auto"` (container-aware cores). */
  size?: number | "auto";
  /** Maximum number of queued tasks waiting for a free worker before rejecting with `CpuPoolQueueFullError` (default: 1024). */
  maxQueue?: number;
  /** Default per-task timeout in milliseconds (`0` disables timeout; default: 30_000). */
  defaultTimeoutMs?: number;
  /** Pre-registered named tasks compiled once per worker thread. */
  tasks?: Record<string, CpuTaskFn<any, any>>;
  /** Eagerly spawn all worker threads at pool creation time (default: false). */
  eager?: boolean;
}

export interface CpuRunOptions {
  /** Per-task timeout in milliseconds (overrides pool `defaultTimeoutMs`; `0` disables). */
  timeoutMs?: number;
  /** Zero-copy transfer list for input `ArrayBuffer`s (detached from caller immediately). */
  transfer?: readonly CpuPoolTransferItem[];
  /** Automatically transfer top-level `ArrayBuffer` / `ArrayBufferView` buffers in the return value back zero-copy. */
  transferOutput?: boolean;
}

export interface CpuPoolStats {
  /** Configured fixed capacity of worker threads. */
  readonly size: number;
  /** Tasks currently executing on worker threads. */
  readonly active: number;
  /** Tasks currently waiting in the backpressure queue. */
  readonly queued: number;
  /** Spawned workers currently idle and ready for immediate dispatch. */
  readonly idle: number;
  /** Total currently spawned worker threads (<= `size`). */
  readonly spawned: number;
  /** Total tasks completed successfully. */
  readonly completed: number;
  /** Total tasks failed with an error. */
  readonly failed: number;
  /** Total tasks that exceeded `timeoutMs`. */
  readonly timedOut: number;
}

export class CpuPoolQueueFullError extends Error {
  readonly code = "CPU_POOL_QUEUE_FULL";
  readonly status = 503;

  constructor(maxQueue: number) {
    super(`CPU worker pool queue is full (maxQueue=${maxQueue})`);
    this.name = "CpuPoolQueueFullError";
  }
}

export class CpuPoolTimeoutError extends Error {
  readonly code = "CPU_POOL_TIMEOUT";
  readonly status = 504;

  constructor(timeoutMs: number) {
    super(`CPU worker task timed out after ${timeoutMs}ms`);
    this.name = "CpuPoolTimeoutError";
  }
}

export class CpuPoolClosedError extends Error {
  readonly code = "CPU_POOL_CLOSED";

  constructor() {
    super("CPU worker pool is closed");
    this.name = "CpuPoolClosedError";
  }
}

interface WorkerRequestMsg {
  id: number;
  taskName?: string;
  source?: string;
  input: unknown;
  transferOutput?: boolean;
}

interface WorkerResponseMsg {
  id: number;
  ok: boolean;
  value?: unknown;
  error?: { name: string; message: string; stack?: string };
}

interface PendingTask {
  readonly id: number;
  readonly taskName?: string;
  readonly source?: string;
  readonly input: unknown;
  readonly transfer?: readonly CpuPoolTransferItem[];
  readonly transferOutput: boolean;
  readonly timeoutMs: number;
  readonly resolve: (value: unknown) => void;
  readonly reject: (err: Error) => void;
  cancelled: boolean;
  settled: boolean;
  timer?: ReturnType<typeof setTimeout>;
}

interface WorkerSlot {
  readonly worker: Worker;
  readonly syncedTasks: Set<string>;
  current: PendingTask | undefined;
  dead: boolean;
}

const WORKER_BOOTSTRAP = `
"use strict";
const { parentPort } = require("node:worker_threads");

const namedTasks = new Map();
const inlineCache = new Map();
const MAX_INLINE_CACHE = 512;

const ctx = {
  transfer(value, transferList) {
    return { __tarvaTransfer: true, value, transfer: transferList || [] };
  },
};

function compileFn(source) {
  let fn = inlineCache.get(source);
  if (!fn) {
    fn = new Function("require", "return (" + source + ");")(require);
    if (typeof fn !== "function") {
      throw new TypeError("CPU task source did not evaluate to a function");
    }
    if (inlineCache.size >= MAX_INLINE_CACHE) {
      const oldest = inlineCache.keys().next().value;
      if (oldest !== undefined) inlineCache.delete(oldest);
    }
    inlineCache.set(source, fn);
  }
  return fn;
}

function collectTransferables(val, out, seen) {
  if (!val || typeof val !== "object") return;
  if (val instanceof ArrayBuffer) {
    if (!seen.has(val)) {
      seen.add(val);
      out.push(val);
    }
    return;
  }
  if (ArrayBuffer.isView(val)) {
    const buf = val.buffer;
    if (buf instanceof ArrayBuffer && !seen.has(buf)) {
      seen.add(buf);
      out.push(buf);
    }
    return;
  }
  if (Array.isArray(val)) {
    for (let i = 0; i < val.length; i++) collectTransferables(val[i], out, seen);
    return;
  }
  const proto = Object.getPrototypeOf(val);
  if (proto === Object.prototype || proto === null) {
    const keys = Object.keys(val);
    for (let i = 0; i < keys.length; i++) collectTransferables(val[keys[i]], out, seen);
  }
}

parentPort.on("message", async (msg) => {
  const { id, taskName, source, input, transferOutput } = msg;
  try {
    let fn;
    if (taskName) {
      if (source) {
        fn = new Function("require", "return (" + source + ");")(require);
        namedTasks.set(taskName, fn);
      } else {
        fn = namedTasks.get(taskName);
      }
      if (typeof fn !== "function") {
        throw new Error('Unknown CPU task "' + taskName + '"');
      }
    } else if (source) {
      fn = compileFn(source);
    } else {
      throw new Error("CPU task requires either taskName or function source");
    }

    const res = await fn(input, ctx);
    if (res && typeof res === "object" && res.__tarvaTransfer === true) {
      const list = Array.isArray(res.transfer) ? res.transfer : [];
      parentPort.postMessage({ id, ok: true, value: res.value }, list);
    } else if (transferOutput) {
      const list = [];
      collectTransferables(res, list, new Set());
      parentPort.postMessage({ id, ok: true, value: res }, list);
    } else {
      parentPort.postMessage({ id, ok: true, value: res });
    }
  } catch (err) {
    const e = err instanceof Error ? err : new Error(String(err));
    parentPort.postMessage({
      id,
      ok: false,
      error: { name: e.name || "Error", message: e.message || String(err), stack: e.stack },
    });
  }
});
`;

function resolvePoolSize(size?: number | "auto"): number {
  if (size === undefined || size === "auto") {
    return detectAvailableCores();
  }
  if (!Number.isInteger(size) || size < 1) {
    throw new RangeError(`CpuPool size must be "auto" or an integer >= 1, got ${String(size)}`);
  }
  return size;
}

/**
 * Fixed-size `node:worker_threads` offload pool for CPU-intensive tasks (hashing, crypto,
 * PDF/report rendering, compression, large JSON transforms) with O(1) queue & stats,
 * backpressure rejection, per-task timeouts, and zero-copy `ArrayBuffer` transfers.
 * Works identically on Node.js, Bun, and `bun build --compile --bytecode` binaries.
 */
export class CpuPool {
  readonly size: number;
  readonly maxQueue: number;
  readonly defaultTimeoutMs: number;

  private readonly namedSources = new Map<string, string>();
  private readonly slots = new Set<WorkerSlot>();
  private readonly idleSlots: WorkerSlot[] = [];

  // O(1) ring/head-indexed FIFO queue
  private queue: Array<PendingTask | undefined> = [];
  private queueHead = 0;
  private queuedCount = 0;

  private activeCount = 0;
  private completedCount = 0;
  private failedCount = 0;
  private timedOutCount = 0;
  private nextTaskId = 1;
  private closed = false;
  private closingPromise: Promise<void> | undefined;

  constructor(options: CpuPoolOptions = {}) {
    this.size = resolvePoolSize(options.size);
    this.maxQueue = Math.max(0, Math.floor(options.maxQueue ?? 1024));
    this.defaultTimeoutMs = Math.max(0, Math.floor(options.defaultTimeoutMs ?? 30_000));

    if (options.tasks) {
      for (const [name, fn] of Object.entries(options.tasks)) {
        this.register(name, fn);
      }
    }

    if (options.eager) {
      for (let i = 0; i < this.size; i++) {
        this.spawnSlot(true);
      }
    }
  }

  /** Registers a named CPU task function (compiled once per worker thread on first use). */
  register<I, O>(name: string, fn: CpuTaskFn<I, O>): this {
    this.namedSources.set(name, fn.toString());
    for (const slot of this.slots) {
      slot.syncedTasks.delete(name);
    }
    return this;
  }

  /** Returns live O(1) pool metrics. */
  stats(): CpuPoolStats {
    return {
      size: this.size,
      active: this.activeCount,
      queued: this.queuedCount,
      idle: this.idleSlots.length,
      spawned: this.slots.size,
      completed: this.completedCount,
      failed: this.failedCount,
      timedOut: this.timedOutCount,
    };
  }

  get isClosed(): boolean {
    return this.closed;
  }

  /**
   * Executes a standalone pure function (sync or async) on a worker thread.
   * Note: `fn` runs in an isolated worker thread and must not capture outer lexical closures.
   */
  run<I, O>(
    fn: CpuTaskFn<I, O>,
    input: I,
    options?: CpuRunOptions,
  ): Promise<O> {
    return this.submit({ source: fn.toString(), input, options }) as Promise<O>;
  }

  /** Executes a previously registered named task on a worker thread. */
  exec<I, O = unknown>(
    taskName: string,
    input: I,
    options?: CpuRunOptions,
  ): Promise<O> {
    if (!this.namedSources.has(taskName)) {
      return Promise.reject(new Error(`CPU task "${taskName}" is not registered`));
    }
    return this.submit({ taskName, input, options }) as Promise<O>;
  }

  private submit(req: {
    taskName?: string;
    source?: string;
    input: unknown;
    options?: CpuRunOptions;
  }): Promise<unknown> {
    if (this.closed) {
      return Promise.reject(new CpuPoolClosedError());
    }

    const canDispatchImmediately = this.idleSlots.length > 0 || this.slots.size < this.size;
    if (!canDispatchImmediately && this.queuedCount >= this.maxQueue) {
      return Promise.reject(new CpuPoolQueueFullError(this.maxQueue));
    }

    const timeoutMs =
      req.options?.timeoutMs !== undefined
        ? Math.max(0, Math.floor(req.options.timeoutMs))
        : this.defaultTimeoutMs;

    return new Promise<unknown>((resolve, reject) => {
      const task: PendingTask = {
        id: this.nextTaskId++,
        taskName: req.taskName,
        source: req.source,
        input: req.input,
        transfer: req.options?.transfer,
        transferOutput: req.options?.transferOutput ?? false,
        timeoutMs,
        resolve,
        reject,
        cancelled: false,
        settled: false,
      };

      if (timeoutMs > 0) {
        task.timer = setTimeout(() => {
          this.handleTimeout(task);
        }, timeoutMs);
        task.timer.unref?.();
      }

      if (this.idleSlots.length > 0) {
        const slot = this.idleSlots.pop()!;
        this.dispatchToSlot(slot, task);
      } else if (this.slots.size < this.size) {
        const slot = this.spawnSlot(false);
        this.dispatchToSlot(slot, task);
      } else {
        this.enqueue(task);
      }
    });
  }

  private enqueue(task: PendingTask): void {
    this.queue.push(task);
    this.queuedCount++;
  }

  private dequeue(): PendingTask | undefined {
    while (this.queueHead < this.queue.length) {
      const task = this.queue[this.queueHead];
      this.queue[this.queueHead] = undefined;
      this.queueHead++;
      if (this.queueHead > 64 && this.queueHead * 2 >= this.queue.length) {
        this.queue = this.queue.slice(this.queueHead);
        this.queueHead = 0;
      }
      if (task && !task.cancelled && !task.settled) {
        this.queuedCount--;
        return task;
      }
    }
    this.queue.length = 0;
    this.queueHead = 0;
    return undefined;
  }

  private spawnSlot(pushIdle: boolean): WorkerSlot {
    const worker = new Worker(WORKER_BOOTSTRAP, { eval: true });
    worker.unref();
    const slot: WorkerSlot = {
      worker,
      syncedTasks: new Set(),
      current: undefined,
      dead: false,
    };
    this.slots.add(slot);
    if (pushIdle) {
      this.idleSlots.push(slot);
    }

    worker.on("message", (msg: WorkerResponseMsg) => {
      this.handleWorkerMessage(slot, msg);
    });

    worker.on("error", (err: Error) => {
      this.handleWorkerCrash(slot, err);
    });

    worker.on("exit", (code: number) => {
      if (!slot.dead) {
        this.handleWorkerCrash(
          slot,
          new Error(`CPU worker exited unexpectedly with code ${code}`),
        );
      }
    });

    return slot;
  }

  private dispatchToSlot(slot: WorkerSlot, task: PendingTask): void {
    slot.current = task;
    this.activeCount++;
    slot.worker.ref();

    const msg: WorkerRequestMsg = {
      id: task.id,
      input: task.input,
      transferOutput: task.transferOutput,
    };

    if (task.taskName) {
      msg.taskName = task.taskName;
      if (!slot.syncedTasks.has(task.taskName)) {
        msg.source = this.namedSources.get(task.taskName);
        slot.syncedTasks.add(task.taskName);
      }
    } else {
      msg.source = task.source;
    }

    try {
      if (task.transfer && task.transfer.length > 0) {
        slot.worker.postMessage(msg, task.transfer as Transferable[]);
      } else {
        slot.worker.postMessage(msg);
      }
    } catch (err) {
      this.activeCount--;
      slot.current = undefined;
      slot.worker.unref();
      if (task.timer) clearTimeout(task.timer);
      if (!task.settled) {
        task.settled = true;
        this.failedCount++;
        task.reject(err instanceof Error ? err : new Error(String(err)));
      }
      this.returnOrPump(slot);
    }
  }

  private handleWorkerMessage(slot: WorkerSlot, msg: WorkerResponseMsg): void {
    const task = slot.current;
    if (!task || task.id !== msg.id) return;

    slot.current = undefined;
    this.activeCount--;
    slot.worker.unref();
    if (task.timer) clearTimeout(task.timer);

    if (!task.settled) {
      task.settled = true;
      if (msg.ok) {
        this.completedCount++;
        task.resolve(msg.value);
      } else {
        this.failedCount++;
        const err = new Error(msg.error?.message ?? "CPU worker task failed");
        err.name = msg.error?.name ?? "Error";
        if (msg.error?.stack) err.stack = msg.error.stack;
        task.reject(err);
      }
    }

    this.returnOrPump(slot);
  }

  private handleTimeout(task: PendingTask): void {
    if (task.settled) return;
    task.settled = true;
    this.timedOutCount++;

    // Check if running on a worker slot
    let runningSlot: WorkerSlot | undefined;
    for (const slot of this.slots) {
      if (slot.current === task) {
        runningSlot = slot;
        break;
      }
    }

    if (runningSlot) {
      runningSlot.current = undefined;
      this.activeCount--;
      this.retireSlot(runningSlot);
      task.reject(new CpuPoolTimeoutError(task.timeoutMs));
      this.pumpQueue();
    } else {
      // Timed out while waiting in queue
      task.cancelled = true;
      this.queuedCount = Math.max(0, this.queuedCount - 1);
      task.reject(new CpuPoolTimeoutError(task.timeoutMs));
    }
  }

  private handleWorkerCrash(slot: WorkerSlot, err: Error): void {
    if (slot.dead) return;
    const task = slot.current;
    slot.current = undefined;
    if (task) {
      this.activeCount--;
      if (task.timer) clearTimeout(task.timer);
      if (!task.settled) {
        task.settled = true;
        this.failedCount++;
        task.reject(err);
      }
    }
    this.retireSlot(slot);
    if (!this.closed) {
      this.pumpQueue();
    }
  }

  private retireSlot(slot: WorkerSlot): void {
    if (slot.dead) return;
    slot.dead = true;
    this.slots.delete(slot);
    const idleIdx = this.idleSlots.indexOf(slot);
    if (idleIdx >= 0) this.idleSlots.splice(idleIdx, 1);
    void slot.worker.terminate().catch(() => {});
  }

  private returnOrPump(slot: WorkerSlot): void {
    if (this.closed || slot.dead) {
      this.retireSlot(slot);
      return;
    }
    const next = this.dequeue();
    if (next) {
      this.dispatchToSlot(slot, next);
    } else {
      this.idleSlots.push(slot);
    }
  }

  private pumpQueue(): void {
    if (this.closed) return;
    while (this.queuedCount > 0 && (this.idleSlots.length > 0 || this.slots.size < this.size)) {
      const next = this.dequeue();
      if (!next) break;
      const slot = this.idleSlots.pop() ?? this.spawnSlot(false);
      this.dispatchToSlot(slot, next);
    }
  }

  /** Cleanly shuts down the pool, rejecting pending queued tasks and terminating all worker threads. */
  async close(): Promise<void> {
    if (this.closingPromise) return this.closingPromise;
    this.closed = true;

    this.closingPromise = (async () => {
      // Reject queued tasks
      while (true) {
        const task = this.dequeue();
        if (!task) break;
        if (task.timer) clearTimeout(task.timer);
        if (!task.settled) {
          task.settled = true;
          task.reject(new CpuPoolClosedError());
        }
      }

      // Terminate all worker threads & reject any active tasks
      const terminations: Promise<number>[] = [];
      for (const slot of Array.from(this.slots)) {
        slot.dead = true;
        const active = slot.current;
        slot.current = undefined;
        if (active) {
          this.activeCount = Math.max(0, this.activeCount - 1);
          if (active.timer) clearTimeout(active.timer);
          if (!active.settled) {
            active.settled = true;
            active.reject(new CpuPoolClosedError());
          }
        }
        terminations.push(slot.worker.terminate());
      }
      this.slots.clear();
      this.idleSlots.length = 0;
      await Promise.allSettled(terminations);
    })();

    return this.closingPromise;
  }
}

/** Creates a fixed-size worker thread pool for CPU-heavy tasks. */
export function createCpuPool(options?: CpuPoolOptions): CpuPool {
  return new CpuPool(options);
}

export const CPU_POOL_KEY = ServiceKey.create<CpuPool>("tarva.cpu");

/** Ambient access to the active Application's CPU worker pool. */
export const Cpu = {
  pool(): CpuPool {
    if (Current.hasService(CPU_POOL_KEY)) {
      return Current.service(CPU_POOL_KEY);
    }
    return Current.app().cpuPool();
  },
  run<I, O>(fn: CpuTaskFn<I, O>, input: I, options?: CpuRunOptions): Promise<O> {
    return Cpu.pool().run(fn, input, options);
  },
  exec<I, O = unknown>(taskName: string, input: I, options?: CpuRunOptions): Promise<O> {
    return Cpu.pool().exec(taskName, input, options);
  },
  stats(): CpuPoolStats {
    return Cpu.pool().stats();
  },
} as const;
