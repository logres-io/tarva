import { randomBytes } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import path from "node:path";
import {
  maintenanceMode,
  type MaintenanceModeOptions,
  type Middleware,
} from "@tarvajs/core";

export const DEFAULT_MAINTENANCE_RELATIVE_PATH = path.join("storage", "framework", "down");

/** JSON schema persisted to `storage/framework/down` by `down` and read by `fileMaintenanceMode`. */
export interface MaintenanceFilePayload {
  readonly time: number;
  readonly retry?: number;
  readonly retryAfterSeconds?: number;
  readonly secret?: string;
  readonly except: readonly string[];
  readonly status: number;
  readonly redirect?: string;
}

/**
 * Atomically writes the maintenance JSON file by writing to a sibling temporary file and
 * renaming it into place so concurrent HTTP workers never observe a partial write.
 */
export function writeMaintenanceFile(filePath: string, payload: MaintenanceFilePayload): void {
  const resolved = path.resolve(filePath);
  const dir = path.dirname(resolved);
  mkdirSync(dir, { recursive: true });
  const tmpPath = path.join(
    dir,
    `.${path.basename(resolved)}.${process.pid}.${randomBytes(6).toString("hex")}.tmp`,
  );
  const json = JSON.stringify(payload, null, 2) + "\n";
  writeFileSync(tmpPath, json, "utf8");
  renameSync(tmpPath, resolved);
}

/** Reads and parses the maintenance JSON file, returning `undefined` when the app is live. */
export function readMaintenanceFile(filePath: string): MaintenanceFilePayload | undefined {
  const resolved = path.resolve(filePath);
  if (!existsSync(resolved)) return undefined;
  try {
    const raw = readFileSync(resolved, "utf8");
    const parsed = JSON.parse(raw) as Partial<MaintenanceFilePayload>;
    const retryAfterSeconds =
      typeof parsed.retryAfterSeconds === "number"
        ? parsed.retryAfterSeconds
        : typeof parsed.retry === "number"
          ? parsed.retry
          : undefined;
    return {
      time: typeof parsed.time === "number" ? parsed.time : Date.now(),
      ...(retryAfterSeconds !== undefined ? { retry: retryAfterSeconds, retryAfterSeconds } : {}),
      ...(typeof parsed.secret === "string" && parsed.secret ? { secret: parsed.secret } : {}),
      except: Array.isArray(parsed.except) ? parsed.except.map(String) : [],
      status: typeof parsed.status === "number" ? parsed.status : 503,
      ...(typeof parsed.redirect === "string" && parsed.redirect ? { redirect: parsed.redirect } : {}),
    };
  } catch {
    return undefined;
  }
}

/** Removes the maintenance file if it exists. Returns `true` if a file was deleted. */
export function deleteMaintenanceFile(filePath: string): boolean {
  const resolved = path.resolve(filePath);
  if (!existsSync(resolved)) return false;
  try {
    unlinkSync(resolved);
    return true;
  } catch (err) {
    if ((err as NodeJS.ErrnoException).code === "ENOENT") return false;
    throw err;
  }
}

/**
 * File-backed Tarva maintenance middleware that reads the atomic JSON maintenance file
 * created by the `down` console command and delegates request handling directly to
 * `@tarvajs/core`'s `maintenanceMode(...)` middleware.
 */
export function fileMaintenanceMode(
  filePath: string = DEFAULT_MAINTENANCE_RELATIVE_PATH,
  defaults: Omit<MaintenanceModeOptions, "active"> = {},
): Middleware {
  const resolved = path.resolve(filePath);
  return (req, next) => {
    const payload = readMaintenanceFile(resolved);
    if (!payload) {
      return next(req);
    }
    const merged: MaintenanceModeOptions = {
      ...defaults,
      active: true,
      retryAfterSeconds: payload.retryAfterSeconds ?? payload.retry ?? defaults.retryAfterSeconds,
      secret: payload.secret ?? defaults.secret,
      redirectTo: payload.redirect ?? defaults.redirectTo,
      except: payload.except.length > 0 ? payload.except : (defaults.except ?? []),
      status: payload.status ?? defaults.status ?? 503,
    };
    return maintenanceMode(merged)(req, next);
  };
}
