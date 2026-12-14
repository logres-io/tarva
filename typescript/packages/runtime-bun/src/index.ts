import type { ServerFactory } from "@seroni/core";
import { BunServerAdapter } from "./bun-server.js";

export { BunServerAdapter } from "./bun-server.js";
export {
  openDatabase,
  openMysqlDriver,
  openPostgresDriver,
  openSqlDriver,
  openSqlite,
  openSqliteDriver,
} from "./sql-bun.js";

export interface RuntimeInfo {
  readonly runtime: "node" | "bun";
  readonly preferredEngine: string;
}

export function runtimeInfo(): RuntimeInfo {
  return {
    runtime: "bun",
    preferredEngine: "Bun.serve",
  };
}

export function defaultServer(): ServerFactory {
  return () => new BunServerAdapter();
}
