import { HttpException, type SeroniRequest, type SeroniResponse } from "@seroni/core";

/**
 * Thrown when an optimistic-locking update fails because the row was modified
 * or deleted concurrently (WHERE id = ? AND version = ? matched 0 rows).
 * Automatically maps to HTTP 409 Conflict through Seroni's exception handler.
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

export const OptimisticLock = {
  /** Formats an optimistic version number as a strong HTTP ETag (`"v3"`). */
  etag(version: number): string {
    return `"v${version}"`;
  },

  /** Attaches the strong `ETag` header for `version` to a response. */
  withEtag(res: SeroniResponse, version: number): SeroniResponse {
    return res.withHeader("ETag", OptimisticLock.etag(version));
  },

  /**
   * Validates the HTTP `If-Match` header against `currentVersion`.
   * Throws HTTP 412 Precondition Failed if `If-Match` is present and does not match.
   * When `requireHeader` is true, also rejects requests missing `If-Match` with 428.
   */
  checkIfMatch(req: SeroniRequest, currentVersion: number, requireHeader = false): void {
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
    const candidates = trimmed.split(",").map((s) => s.trim().replace(/^W\//, ""));
    if (!candidates.includes(expected)) {
      throw new HttpException(
        412,
        `Precondition failed: expected ETag ${expected} but received ${trimmed}.`,
      );
    }
  },
} as const;
