import { HttpException, type TarvaRequest, type TarvaResponse } from "@tarvajs/core";

/**
 * Thrown when an optimistic-locking update fails because the row was modified
 * or deleted concurrently (WHERE id = ? AND version = ? matched 0 rows).
 * Automatically maps to HTTP 409 Conflict through Tarva's exception handler.
 */
export class OptimisticLockException extends HttpException {
  readonly table: string;
  readonly id: unknown;
  readonly expectedVersion: number;

  constructor(table: string, id: unknown, expectedVersion: number, message?: string) {
    super(
      409,
      message ??
        `Concurrent modification detected on "${table}" (id=${String(id)}, expected version=${expectedVersion}).`,
    );
    this.name = "OptimisticLockException";
    this.table = table;
    this.id = id;
    this.expectedVersion = expectedVersion;
  }
}

function parseEtagVersion(token: string): number | undefined {
  let s = token.trim();
  if (s.startsWith("W/") || s.startsWith("w/")) {
    s = s.slice(2).trim();
  }
  if (s.length >= 2 && s.startsWith('"') && s.endsWith('"')) {
    s = s.slice(1, -1);
  }
  if (!s) return undefined;
  const dashV = s.lastIndexOf("-v");
  const numStr = dashV >= 0 ? s.slice(dashV + 2) : s.startsWith("v") ? s.slice(1) : s;
  if (!/^\d+$/.test(numStr)) return undefined;
  const parsed = Number(numStr);
  return Number.isSafeInteger(parsed) ? parsed : undefined;
}

export const OptimisticLock = {
  /** Formats an optimistic version number as a strong HTTP ETag (`"v3"`). */
  etag(version: number): string {
    return `"v${version}"`;
  },

  /**
   * Formats an optimistic version number as a weak HTTP ETag (`W/"v3"` or `W/"<id>-v3"`),
   * matching Tarva Java's `Models.etag(model)` format when `id` is supplied.
   */
  weakEtag(version: number, id?: string | number): string {
    return id !== undefined ? `W/"${id}-v${version}"` : `W/"v${version}"`;
  },

  /** Extracts the numeric version from a strong or weak ETag (`"v3"`, `W/"v3"`, `W/"42-v3"`, `"3"`). */
  parseVersion(etag: string): number | undefined {
    return parseEtagVersion(etag);
  },

  /** Attaches the strong `ETag` header for `version` to a response. */
  withEtag(res: TarvaResponse, version: number): TarvaResponse {
    return res.withHeader("ETag", OptimisticLock.etag(version));
  },

  /**
   * Validates the HTTP `If-Match` header against `currentVersion`.
   * Accepts both strong (`"v3"`, `"42-v3"`, `"3"`) and weak (`W/"v3"`, `w/"v3"`, `W/"42-v3"`)
   * ETags seamlessly (matching Tarva Java's `Models.checkIfMatch`), as well as `*` and
   * comma-separated ETag lists.
   * Throws HTTP 412 Precondition Failed if `If-Match` is present and does not match.
   * When `requireHeader` is true, also rejects requests missing `If-Match` with 428.
   */
  checkIfMatch(req: TarvaRequest, currentVersion: number, requireHeader = false): void {
    const raw = req.header("if-match");
    if (!raw) {
      if (requireHeader) {
        throw new HttpException(428, "If-Match header is required for this update.");
      }
      return;
    }
    const trimmed = raw.trim();
    if (trimmed === "*") return;
    const expected = OptimisticLock.etag(currentVersion);
    const matched = trimmed.split(",").some((part) => {
      const stripped = part.trim();
      if (stripped === "*") return true;
      const version = parseEtagVersion(stripped);
      return version !== undefined && version === currentVersion;
    });
    if (!matched) {
      throw new HttpException(
        412,
        `Precondition failed: expected ETag ${expected} but received ${trimmed}.`,
      );
    }
  },
} as const;
