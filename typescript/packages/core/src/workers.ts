import { readFileSync } from "node:fs";
import net from "node:net";
import os from "node:os";
import { ConfigError } from "./env.js";

export const WORKER_ID_ENV = "TARVA_HTTP_WORKER_ID";
export const WORKER_COUNT_ENV = "TARVA_HTTP_WORKER_COUNT";
export const WORKER_ROLE_ENV = "TARVA_WORKER_ROLE";

export type WorkerRole = "primary" | "http" | "queue";
export type WorkerCountSpec = number | "auto" | string;

export interface CpuDetectionOptions {
  /** Override host parallelism (primarily for tests). */
  hostCores?: number;
  /** Override Linux cgroup v2 `cpu.max` path. */
  cgroupV2Path?: string;
  /** Override Linux cgroup v1 `cpu.cfs_quota_us` path. */
  cgroupV1QuotaPath?: string;
  /** Override Linux cgroup v1 `cpu.cfs_period_us` path. */
  cgroupV1PeriodPath?: string;
  /** Override `process.platform` check (primarily for tests). */
  platform?: NodeJS.Platform;
}

export interface HttpWorkerInfo {
  readonly isWorker: boolean;
  readonly isPrimary: boolean;
  readonly isQueueWorker: boolean;
  readonly workerId: number;
  readonly workerCount: number;
  readonly role: WorkerRole;
}

/**
 * Parses Linux cgroup v2 `/sys/fs/cgroup/cpu.max` content (`"<quota> <period>"`).
 * Returns `undefined` when unlimited (`"max ..."`) or malformed.
 */
export function parseCgroupCpuMax(content: string): number | undefined {
  const parts = content.trim().split(/\s+/);
  if (parts.length < 2) return undefined;
  const [rawQuota, rawPeriod] = parts;
  if (!rawQuota || !rawPeriod || rawQuota === "max") return undefined;
  const quota = Number.parseInt(rawQuota, 10);
  const period = Number.parseInt(rawPeriod, 10);
  if (!Number.isFinite(quota) || !Number.isFinite(period) || quota <= 0 || period <= 0) {
    return undefined;
  }
  return Math.max(1, Math.floor(quota / period));
}

function readCgroupV2Cores(path: string): number | undefined {
  try {
    return parseCgroupCpuMax(readFileSync(path, "utf8"));
  } catch {
    return undefined;
  }
}

function readCgroupV1Cores(quotaPath: string, periodPath: string): number | undefined {
  try {
    const quota = Number.parseInt(readFileSync(quotaPath, "utf8").trim(), 10);
    const period = Number.parseInt(readFileSync(periodPath, "utf8").trim(), 10);
    if (!Number.isFinite(quota) || !Number.isFinite(period) || quota <= 0 || period <= 0) {
      return undefined;
    }
    return Math.max(1, Math.floor(quota / period));
  } catch {
    return undefined;
  }
}

/**
 * Detects available CPU cores with Linux container awareness:
 * starts from `os.availableParallelism()` and caps by Linux cgroup v2
 * (`/sys/fs/cgroup/cpu.max`) or cgroup v1 (`cpu.cfs_quota_us` / `cpu.cfs_period_us`).
 * Always returns an integer >= 1.
 */
export function detectAvailableCores(options?: CpuDetectionOptions): number {
  const hostRaw =
    options?.hostCores ??
    (typeof os.availableParallelism === "function" ? os.availableParallelism() : os.cpus().length);
  const hostCores = Math.max(1, Math.floor(Number.isFinite(hostRaw) ? hostRaw : 1));

  const platform = options?.platform ?? process.platform;
  const hasExplicitCgroup =
    options?.cgroupV2Path !== undefined ||
    options?.cgroupV1QuotaPath !== undefined ||
    options?.cgroupV1PeriodPath !== undefined;

  if (platform !== "linux" && !hasExplicitCgroup) {
    return hostCores;
  }

  const v2Path = options?.cgroupV2Path ?? "/sys/fs/cgroup/cpu.max";
  const v2Cores = readCgroupV2Cores(v2Path);
  if (v2Cores !== undefined) {
    return Math.max(1, Math.min(hostCores, v2Cores));
  }

  const v1QuotaPath = options?.cgroupV1QuotaPath ?? "/sys/fs/cgroup/cpu/cpu.cfs_quota_us";
  const v1PeriodPath = options?.cgroupV1PeriodPath ?? "/sys/fs/cgroup/cpu/cpu.cfs_period_us";
  const v1Cores = readCgroupV1Cores(v1QuotaPath, v1PeriodPath);
  if (v1Cores !== undefined) {
    return Math.max(1, Math.min(hostCores, v1Cores));
  }

  return hostCores;
}

/**
 * Resolves a worker count specification (`undefined`, `1`, `N`, `"auto"`, or numeric string)
 * into a concrete positive integer >= 1.
 */
export function resolveWorkerCount(spec?: WorkerCountSpec, availableCores?: number): number {
  if (spec === undefined) return 1;
  if (typeof spec === "number") {
    if (!Number.isInteger(spec) || spec < 1) {
      throw new ConfigError(`HTTP_WORKERS must be 'auto' or an integer >= 1, got '${spec}'`);
    }
    return spec;
  }
  const trimmed = spec.trim().toLowerCase();
  if (trimmed === "") return 1;
  if (trimmed === "auto") {
    return Math.max(1, Math.floor(availableCores ?? detectAvailableCores()));
  }
  if (!/^\d+$/.test(trimmed)) {
    throw new ConfigError(`HTTP_WORKERS must be 'auto' or an integer >= 1, got '${spec}'`);
  }
  const parsed = Number.parseInt(trimmed, 10);
  if (!Number.isSafeInteger(parsed) || parsed < 1) {
    throw new ConfigError(`HTTP_WORKERS must be 'auto' or an integer >= 1, got '${spec}'`);
  }
  return parsed;
}

/**
 * Splits a database connection pool budget across `workers` HTTP processes so total
 * connections never exceed `max_connections` while keeping at least 2 connections per worker
 * when `workers > 1`.
 */
export function splitPoolSize(poolMax: number, workers: number): number {
  const safeMax = Math.max(1, Math.floor(Number.isFinite(poolMax) ? poolMax : 16));
  const safeWorkers = Math.max(1, Math.floor(Number.isFinite(workers) ? workers : 1));
  if (safeWorkers <= 1) {
    return safeMax;
  }
  return Math.max(2, Math.floor(safeMax / safeWorkers));
}

/**
 * Inspects current process role and multi-worker HTTP metadata from environment variables.
 */
export function getHttpWorkerInfo(
  env: Record<string, string | undefined> = process.env,
): HttpWorkerInfo {
  const rawRole = env[WORKER_ROLE_ENV]?.trim().toLowerCase();
  const rawId = env[WORKER_ID_ENV];
  const rawCount = env[WORKER_COUNT_ENV];

  const parsedId = rawId && /^\d+$/.test(rawId) ? Number.parseInt(rawId, 10) : 0;
  const parsedCount = rawCount && /^\d+$/.test(rawCount) ? Number.parseInt(rawCount, 10) : 1;

  if (rawRole === "queue") {
    return {
      isWorker: false,
      isPrimary: false,
      isQueueWorker: true,
      workerId: 0,
      workerCount: Math.max(1, parsedCount),
      role: "queue",
    };
  }

  if (parsedId >= 1) {
    return {
      isWorker: true,
      isPrimary: false,
      isQueueWorker: false,
      workerId: parsedId,
      workerCount: Math.max(parsedId, parsedCount),
      role: "http",
    };
  }

  return {
    isWorker: false,
    isPrimary: true,
    isQueueWorker: false,
    workerId: 0,
    workerCount: Math.max(1, parsedCount),
    role: "primary",
  };
}

export function isPrimaryProcess(env: Record<string, string | undefined> = process.env): boolean {
  return getHttpWorkerInfo(env).isPrimary;
}

export function isHttpWorker(env: Record<string, string | undefined> = process.env): boolean {
  return getHttpWorkerInfo(env).isWorker;
}

export function isQueueWorker(env: Record<string, string | undefined> = process.env): boolean {
  return getHttpWorkerInfo(env).isQueueWorker;
}

/**
 * Returns `true` when background workers (queue consumers, schedulers) should start
 * in this process. Always returns `false` inside HTTP worker processes so jobs and
 * scheduled tasks run once rather than duplicating across all `N` HTTP workers.
 */
export function shouldRunBackgroundWorkers(
  env: Record<string, string | undefined> = process.env,
): boolean {
  const info = getHttpWorkerInfo(env);
  return !info.isWorker;
}

/**
 * Computes `[command, ...args]` to re-launch the current entrypoint cleanly across
 * `bun run`, `bun build --compile --bytecode` AOT binaries (`/$bunfs/...`), and `node`.
 */
export function resolveSpawnCommand(): readonly string[] {
  const arg1 = process.argv[1];
  const isBunCompiled =
    typeof arg1 === "string" &&
    (arg1.startsWith("/$bunfs/") || arg1.startsWith("B:/~BUN/") || arg1.startsWith("B:\\~BUN\\"));
  if (isBunCompiled) {
    return [process.execPath, ...process.argv.slice(2)];
  }
  const execArgv = Array.isArray(process.execArgv) ? process.execArgv : [];
  return [process.execPath, ...execArgv, ...process.argv.slice(1)];
}

/**
 * Reserves an ephemeral free TCP port on `host` (used when `port === 0` with `workers > 1`
 * so all `N` workers bind the exact same port).
 */
export function allocateEphemeralPort(host: string): Promise<number> {
  return new Promise((resolve, reject) => {
    const probe = net.createServer();
    probe.unref();
    probe.once("error", reject);
    probe.listen(0, host, () => {
      const addr = probe.address();
      if (!addr || typeof addr === "string") {
        probe.close(() => reject(new Error("failed to allocate ephemeral port")));
        return;
      }
      const allocated = addr.port;
      probe.close((err) => (err ? reject(err) : resolve(allocated)));
    });
  });
}
