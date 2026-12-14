import type {
  RequestDispatcher,
  RunningServer,
  ServeOptions,
  ServerAdapter,
  ServerFactory,
} from "@seroni/core";
import { NodeHttpServerAdapter } from "./node-http-server.js";
import { tryLoadUws, UwsServerAdapter } from "./uws-server.js";

export { NodeHttpServerAdapter } from "./node-http-server.js";
export { UwsServerAdapter, tryLoadUws } from "./uws-server.js";
export {
  openDatabase,
  openMysqlDriver,
  openPostgresDriver,
  openSqlDriver,
  openSqlite,
  openSqliteDriver,
} from "./sql-node.js";

export interface RuntimeInfo {
  readonly runtime: "node" | "bun";
  readonly preferredEngine: string;
}

export function runtimeInfo(): RuntimeInfo {
  return {
    runtime: "node",
    preferredEngine: process.env["HTTP_ENGINE"] === "node" ? "node:http" : "uWebSockets.js",
  };
}

/**
 * Standard Node.js HTTP server adapter: uses `uWebSockets.js` by default, automatically falling
 * back to `node:http` with a warning if the platform lacks a prebuilt uWS binary (or when
 * `HTTP_ENGINE=node` is explicitly set).
 */
export class AutoNodeServerAdapter implements ServerAdapter {
  private resolvedEngine = "uWebSockets.js";

  get engine(): string {
    return this.resolvedEngine;
  }

  async listen(dispatcher: RequestDispatcher, options?: ServeOptions): Promise<RunningServer> {
    if (process.env["HTTP_ENGINE"]?.toLowerCase() !== "node") {
      const uws = await tryLoadUws();
      if (uws) {
        this.resolvedEngine = "uWebSockets.js";
        return new UwsServerAdapter(uws).listen(dispatcher, options);
      }
      process.stderr.write(
        `${new Date().toISOString()} WARN  uWebSockets.js unavailable on this platform; falling back to node:http\n`,
      );
    }
    this.resolvedEngine = "node:http";
    return new NodeHttpServerAdapter().listen(dispatcher, options);
  }
}

export function defaultServer(): ServerFactory {
  return () => new AutoNodeServerAdapter();
}
