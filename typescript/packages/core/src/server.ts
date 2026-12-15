import type { TarvaRequest, TarvaResponse } from "./http/types.js";
import type { WorkerCountSpec } from "./workers.js";

export interface ServeOptions {
  host?: string;
  port?: number;
  /** Number of HTTP worker processes (`1`, `N`, or `"auto"`). Defaults to `HTTP_WORKERS` env or `1`. */
  workers?: WorkerCountSpec;
  /** Enable `SO_REUSEPORT` on the listening socket (auto-enabled when `workers > 1`). */
  reusePort?: boolean;
  /** Graceful shutdown timeout in ms when stopping multi-worker processes (default: 5000). */
  shutdownTimeoutMs?: number;
  /** Install `SIGINT`/`SIGTERM` signal handlers on the primary coordinator (default: `true` when `workers > 1`). */
  handleSignals?: boolean;
}

export interface RunningServer {
  readonly engine: string;
  readonly host: string;
  readonly port: number;
  readonly url: string;
  readonly workers: number;
  readonly workerId?: number;
  close(): Promise<void>;
}

export type RequestDispatcher = (request: TarvaRequest) => Promise<TarvaResponse>;

export interface ServerAdapter {
  readonly engine: string;
  listen(dispatcher: RequestDispatcher, options?: ServeOptions): Promise<RunningServer>;
}

export type ServerFactory = () => ServerAdapter;
