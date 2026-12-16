import { PendingRequest } from "./pending-request.js";
import type { ClientResponse } from "./response.js";

/**
 * Concurrent outbound HTTP request pool used inside `Http.pool((pool) => ...)`.
 * Each `pool.as(key)` returns a fluent `PendingRequest` whose executed promise is collected and
 * resolved concurrently via `Promise.all`.
 */
export class HttpPool {
  private readonly entries: Array<{ readonly key: string; readonly promise: Promise<ClientResponse> }> = [];
  private autoIndex = 0;

  /** Starts a named pooled request; supports full `PendingRequest` chaining before execution. */
  as(key: string): PendingRequest {
    return PendingRequest.withPoolRecorder((promise) => {
      this.entries.push({ key, promise });
    });
  }

  /** Starts an auto-indexed pooled request (`"0"`, `"1"`, ...). */
  request(): PendingRequest {
    const key = String(this.autoIndex++);
    return this.as(key);
  }

  /** @internal */
  async settle(): Promise<Record<string, ClientResponse>> {
    const responses = await Promise.all(this.entries.map((e) => e.promise));
    const result: Record<string, ClientResponse> = {};
    for (let i = 0; i < this.entries.length; i++) {
      result[this.entries[i]!.key] = responses[i]!;
    }
    return result;
  }
}
